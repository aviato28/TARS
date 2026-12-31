// Gargantua sync: a Cloudflare Worker with D1 (binding DB) and R2 (binding FILES).
const MAX_WAITING = 20;
const PAGE = 500;
const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ';

const json = (data, status = 200) =>
  new Response(JSON.stringify(data), { status, headers: { 'content-type': 'application/json' } });

async function sha256(text) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(bytes)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

function pairingCode() {
  return [...crypto.getRandomValues(new Uint8Array(6))].map((b) => LETTERS[b % LETTERS.length]).join('');
}

async function register(request, env) {
  const { token } = await request.json();
  if (typeof token !== 'string' || !/^[0-9a-f]{64}$/.test(token)) return json({ error: 'bad token' }, 400);
  const hash = await sha256(token);
  const find = () => env.DB.prepare('SELECT code, status FROM devices WHERE token_hash = ?').bind(hash).first();
  let device = await find();
  if (!device) {
    // Keep only the newest few unapproved devices.
    await env.DB.prepare(
      "DELETE FROM devices WHERE status = 'waiting' AND token_hash NOT IN " +
      "(SELECT token_hash FROM devices WHERE status = 'waiting' ORDER BY created_at DESC LIMIT ?)",
    ).bind(MAX_WAITING - 1).run();
    await env.DB.prepare('INSERT OR IGNORE INTO devices (token_hash, code, created_at) VALUES (?, ?, ?)')
      .bind(hash, pairingCode(), Date.now()).run();
    device = await find();
  }
  return device ? json(device) : json({ error: 'try again' }, 503);
}

async function approved(request, env) {
  const m = (request.headers.get('authorization') || '').match(/^Bearer ([0-9a-f]{64})$/);
  if (!m) return false;
  const row = await env.DB.prepare("SELECT 1 FROM devices WHERE token_hash = ? AND status = 'approved'")
    .bind(await sha256(m[1])).first();
  return !!row;
}

async function pull(url, env) {
  const since = Number(url.searchParams.get('since')) || 0;
  const { results } = await env.DB.prepare(
    'SELECT id, kind, parent, ord, title, body, updated_at, deleted, seq FROM items WHERE seq > ? ORDER BY seq LIMIT ?',
  ).bind(since, PAGE).all();
  const cursor = results.length ? results[results.length - 1].seq : since;
  return json({ items: results, cursor, more: results.length === PAGE });
}

const parse = (text) => { try { return JSON.parse(text) || {}; } catch { return {}; } };

// Last write wins per item; tick lists merge line by line, each line carrying its own "at".
export function merge(old, incoming) {
  if (!old) return incoming;
  const a = parse(old.body);
  const b = parse(incoming.body);
  const newer = incoming.updated_at >= old.updated_at;
  const isTicks = old.kind === 'block' && incoming.kind === 'block' && a.type === 'ticks' && b.type === 'ticks';
  if (!isTicks || old.deleted || incoming.deleted) return newer ? incoming : null;
  const [base, other] = newer ? [b, a] : [a, b];
  const theirs = new Map((other.lines || []).map((l) => [l.id, l]));
  base.lines = (base.lines || []).map((line) => {
    const t = theirs.get(line.id);
    return t && (t.at || 0) > (line.at || 0) ? { ...line, done: t.done, at: t.at } : line;
  });
  return { ...(newer ? incoming : old), body: JSON.stringify(base), updated_at: Math.max(old.updated_at, incoming.updated_at) };
}

async function push(request, env) {
  const { items } = await request.json();
  if (!Array.isArray(items) || items.length > 100) return json({ error: 'bad items' }, 400);
  for (const raw of items) {
    if (!raw || typeof raw.id !== 'string' || typeof raw.kind !== 'string' || !raw.id || !raw.kind) continue;
    const item = {
      id: raw.id, kind: raw.kind, parent: String(raw.parent || ''), ord: Number(raw.ord) || 0,
      title: String(raw.title || ''), body: typeof raw.body === 'string' ? raw.body : JSON.stringify(raw.body || {}),
      updated_at: Number(raw.updated_at) || 0, deleted: raw.deleted ? 1 : 0,
    };
    const old = await env.DB.prepare('SELECT * FROM items WHERE id = ?').bind(item.id).first();
    const next = merge(old, item);
    if (!next) continue;
    await env.DB.prepare(
      'INSERT INTO items (id, kind, parent, ord, title, body, updated_at, deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?) ' +
      'ON CONFLICT(id) DO UPDATE SET kind = excluded.kind, parent = excluded.parent, ord = excluded.ord, ' +
      'title = excluded.title, body = excluded.body, updated_at = excluded.updated_at, deleted = excluded.deleted',
    ).bind(next.id, next.kind, next.parent, next.ord, next.title, next.body, next.updated_at, next.deleted).run();
  }
  return json({ ok: true });
}

async function files(request, env, encoded) {
  let name;
  try { name = decodeURIComponent(encoded); } catch { return json({ error: 'bad name' }, 400); }
  if (!name || name === '.' || name === '..' || /[\/\\\u0000]/.test(name)) return json({ error: 'bad name' }, 400);
  if (request.method === 'PUT') {
    await env.FILES.put(name, request.body, {
      httpMetadata: { contentType: request.headers.get('content-type') || 'application/octet-stream' },
    });
    return json({ ok: true });
  }
  if (request.method !== 'GET') return json({ error: 'method' }, 405);
  const object = await env.FILES.get(name);
  if (!object) return json({ error: 'not found' }, 404);
  return new Response(object.body, {
    headers: { 'content-type': object.httpMetadata?.contentType || 'application/octet-stream' },
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    try {
      if (url.pathname === '/v1/register' && request.method === 'POST') return await register(request, env);
      if (!(await approved(request, env))) return json({ error: 'not approved' }, 401);
      if (url.pathname === '/v1/items' && request.method === 'GET') return await pull(url, env);
      if (url.pathname === '/v1/items' && request.method === 'POST') return await push(request, env);
      if (url.pathname.startsWith('/v1/files/')) return await files(request, env, url.pathname.slice('/v1/files/'.length));
      return json({ error: 'not found' }, 404);
    } catch (e) {
      console.error(e);
      return json({ error: 'server error' }, 500);
    }
  },
};
