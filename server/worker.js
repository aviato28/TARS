// Gargantua sync: a Cloudflare Worker with D1 (binding DB), R2 (binding FILES), an hourly cron,
// and optional bindings BEEN_DB (D1) and BEEN_FILES (R2) that trip attachments are copied from.
const MAX_WAITING = 20;
const PAGE = 500;
const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ';
const CHECK_GAP = 5 * 60e3;          // a parcel is checked at most once per 5 minutes
const MAX_ART = 2 * 1024 * 1024;     // images through /v1/art stop at 2 MB
const ART_HOSTS = new Set(['images.metahub.space', 'live.metahub.space', 'static.tvmaze.com',
  'covers.openlibrary.org', 'm.media-amazon.com']);
const ARCHIVE = /(^|\.)archive\.org$/;
const PARCEL_HOSTS = new Set(['www.bluedart.com', 'kn.shiprocket.co']);
// Trip attachments in the Been app's database. Adjust these names here if its schema differs.
const BEEN = { table: 'attachments', id: 'id', trip: 'trip_id', name: 'name', key: 'r2_key', mime: 'mime' };
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const IST = 5.5 * 3600e3;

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

// Returns { scope } for an approved device, else null. Scope 'all' or 'watch' (see permits).
async function device(request, env) {
  const m = (request.headers.get('authorization') || '').match(/^Bearer ([0-9a-f]{64})$/);
  if (!m) return null;
  const hash = await sha256(m[1]);
  try {
    const row = await env.DB.prepare("SELECT scope FROM devices WHERE token_hash = ? AND status = 'approved'")
      .bind(hash).first();
    return row ? { scope: row.scope || 'all' } : null;
  } catch {
    // Before upgrade-1.1.sql has run there is no scope column; every approved device is 'all'.
    const row = await env.DB.prepare("SELECT 1 AS ok FROM devices WHERE token_hash = ? AND status = 'approved'")
      .bind(hash).first();
    return row ? { scope: 'all' } : null;
  }
}

// A 'watch' device may use only its watch list, title search and artwork.
export function permits(scope, path, type) {
  if (scope === 'all') return true;
  if (path === '/v1/items' || path === '/v1/art') return true;
  return path === '/v1/find' && type === 'watch';
}

// A restricted device may push only kind 'watch', and never over a row of another kind.
export const pushable = (scope, kind, old) =>
  scope === 'all' || (kind === 'watch' && (!old || old.kind === 'watch'));

async function pull(url, env, scope) {
  const since = Number(url.searchParams.get('since')) || 0;
  const only = scope === 'all' ? '' : " AND kind = 'watch'";
  const { results } = await env.DB.prepare(
    'SELECT id, kind, parent, ord, title, body, updated_at, deleted, seq FROM items WHERE seq > ?' + only +
    ' ORDER BY seq LIMIT ?',
  ).bind(since, PAGE).all();
  const cursor = results.length ? results[results.length - 1].seq : since;
  return json({ items: results, cursor, more: results.length === PAGE });
}

const parse = (text) => { try { return JSON.parse(text) || {}; } catch { return {}; } };

// Last write wins per item; tick lists and groups merge line by line, each line carrying its own "at".
export function merge(old, incoming) {
  if (!old) return incoming;
  const a = parse(old.body);
  const b = parse(incoming.body);
  const newer = incoming.updated_at >= old.updated_at;
  const isTicks = old.kind === 'block' && incoming.kind === 'block' && a.type === b.type &&
    (a.type === 'ticks' || a.type === 'groups');
  if (!isTicks || old.deleted || incoming.deleted) return newer ? incoming : null;
  const [base, other] = newer ? [b, a] : [a, b];
  const lines = (x) => (x.type === 'groups' ? (x.groups || []).flatMap((g) => g.lines || []) : x.lines || []);
  const theirs = new Map(lines(other).map((l) => [l.id, l]));
  const fix = (line) => {
    const t = theirs.get(line.id);
    return t && (t.at || 0) > (line.at || 0) ? { ...line, done: t.done, at: t.at } : line;
  };
  const merged = base.type === 'groups'
    ? { ...base, groups: (base.groups || []).map((g) => ({ ...g, lines: (g.lines || []).map(fix) })) }
    : { ...base, lines: (base.lines || []).map(fix) };
  return { ...(newer ? incoming : old), body: JSON.stringify(merged), updated_at: Math.max(old.updated_at, incoming.updated_at) };
}

async function push(request, env, scope) {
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
    if (!pushable(scope, item.kind, old)) continue;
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

// ---- Title search (watch and book) ----

const str = (v) => (v == null ? '' : String(v));
const yearOf = (s) => /(\d{4})/.exec(str(s))?.[1] || '';
const safeUrl = (s) => { try { return new URL(s); } catch { return null; } };

async function getJson(url) {
  const res = await fetch(url, { headers: { 'user-agent': 'gargantua-sync' }, signal: AbortSignal.timeout(6000) })
    .catch(() => null);
  return res && res.ok ? res.json().catch(() => null) : null;
}

// Exact title matches first; at most three results.
function rank(list, q) {
  const ql = q.toLowerCase();
  const seen = new Set();
  return list
    .filter((r) => r.title && !seen.has(r.title + r.year + r.type) && seen.add(r.title + r.year + r.type))
    .sort((a, b) => (b.title.toLowerCase() === ql) - (a.title.toLowerCase() === ql))
    .slice(0, 3);
}

async function findWatch(q) {
  const enc = encodeURIComponent(q);
  const base = 'https://v3-cinemeta.strem.io/catalog';
  const [movies, shows] = await Promise.all([
    getJson(`${base}/movie/top/search=${enc}.json`),
    getJson(`${base}/series/top/search=${enc}.json`),
  ]);
  const cinemeta = (data, type) => (data?.metas || []).map((m) => ({
    title: str(m.name), year: yearOf(m.releaseInfo), type, by: '',
    imdb: str(m.imdb_id || (/^tt\d+$/.test(str(m.id)) ? m.id : '')), poster: str(m.poster),
  }));
  let out = [...cinemeta(movies, 'movie'), ...cinemeta(shows, 'show')];
  if (out.length < 3) {
    const tv = await getJson(`https://api.tvmaze.com/search/shows?q=${enc}`);
    out = out.concat((Array.isArray(tv) ? tv : []).filter((r) => r.show).map(({ show: s }) => ({
      title: str(s.name), year: str(s.premiered).slice(0, 4), type: 'show', by: '',
      imdb: str(s.externals?.imdb), poster: str(s.image?.original || s.image?.medium),
    })));
  }
  return rank(out, q);
}

async function findBook(q) {
  const data = await getJson(`https://openlibrary.org/search.json?q=${encodeURIComponent(q)}&limit=3`);
  return rank((data?.docs || []).map((d) => ({
    title: str(d.title), year: str(d.first_publish_year), type: 'book', by: str(d.author_name?.[0]), imdb: '',
    poster: d.cover_i ? `https://covers.openlibrary.org/b/id/${Number(d.cover_i)}-L.jpg` : '',
  })), q);
}

async function find(url) {
  const type = url.searchParams.get('type');
  const q = (url.searchParams.get('q') || '').trim().slice(0, 100);
  if (type !== 'watch' && type !== 'book') return json({ error: 'bad type' }, 400);
  if (!q) return json({ results: [] });
  const results = type === 'watch' ? await findWatch(q) : await findBook(q);
  return json({ results });
}

// ---- Outbound fetches: only allowed hosts, redirects checked by hand ----

// allow(hostname, hop) says whether a host may be fetched at that hop. Returns a Response, or null if refused.
async function fetchVia(start, allow) {
  let next = start;
  for (let hop = 0; hop < 4; hop++) {
    const u = safeUrl(next);
    if (!u || u.protocol !== 'https:' || !allow(u.hostname, hop)) return null;
    const res = await fetch(u.href, {
      redirect: 'manual', headers: { 'user-agent': 'gargantua-sync' }, signal: AbortSignal.timeout(8000),
    });
    const loc = res.headers.get('location');
    if (res.status >= 300 && res.status < 400 && loc) { next = new URL(loc, u).href; continue; }
    return res;
  }
  return null;
}

async function art(url) {
  let res;
  try {
    res = await fetchVia(url.searchParams.get('url') || '', (h, hop) => (hop === 0 ? ART_HOSTS.has(h) : ARCHIVE.test(h)));
  } catch { res = null; }
  if (!res || !res.ok || !res.body) return json({ error: 'no image' }, 502);
  const type = res.headers.get('content-type') || '';
  if (!/^image\/(jpeg|png|gif|webp)/.test(type)) { res.body.cancel(); return json({ error: 'not an image' }, 415); }
  if (Number(res.headers.get('content-length')) > MAX_ART) { res.body.cancel(); return json({ error: 'too big' }, 413); }
  const reader = res.body.getReader();
  const parts = [];
  let size = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    size += value.byteLength;
    if (size > MAX_ART) { reader.cancel(); return json({ error: 'too big' }, 413); }
    parts.push(value);
  }
  return new Response(new Blob(parts, { type }), { headers: { 'content-type': type, 'cache-control': 'private, max-age=86400' } });
}

// ---- Parcel tracking ----

const clean = (s) => String(s).replace(/<[^>]*>/g, ' ').replace(/&nbsp;/g, ' ').replace(/&#39;|&#x27;/g, "'")
  .replace(/&quot;/g, '"').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&').replace(/\s+/g, ' ').trim();
const visibleText = (html) => clean(String(html).replace(/<script[\s\S]*?<\/script>|<style[\s\S]*?<\/style>/gi, ' '));

// Epoch ms from "2026-12-31 09:54", "31 Dec 2026 09:54 AM" or "31 Dec, 9:54 AM". Times are IST.
export function toEpoch(s) {
  const text = str(s).trim();
  const iso = /^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2}))?)?$/.exec(text);
  if (iso) return Date.UTC(+iso[1], +iso[2] - 1, +iso[3], +(iso[4] || 0), +(iso[5] || 0), +(iso[6] || 0)) - IST;
  const m = /(\d{1,2})\s+([A-Za-z]{3})[a-z]*\.?,?\s*(\d{4})?,?\s*(?:(\d{1,2}):(\d{2})\s*(AM|PM)?)?/i.exec(text);
  const mon = m ? MONTHS.findIndex((x) => x.toLowerCase() === m[2].toLowerCase()) : -1;
  if (mon < 0) return 0;
  let h = +(m[4] || 0);
  if (m[6]) h = (h % 12) + (/pm/i.test(m[6]) ? 12 : 0);
  const year = m[3] ? +m[3] : new Date().getUTCFullYear();
  return Date.UTC(year, mon, +m[1], h, +(m[5] || 0)) - IST;
}

// "31 Dec, 9:54 AM" in IST from epoch ms.
function formatWhen(at) {
  const d = new Date(at + IST);
  const h = d.getUTCHours();
  return `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]}, ${h % 12 || 12}:${String(d.getUTCMinutes()).padStart(2, '0')} ${h < 12 ? 'AM' : 'PM'}`;
}

const scan = (place, text, dateStr) => {
  const at = toEpoch(dateStr);
  return { at, when: at ? formatWhen(at) : dateStr, place, text };
};

// 4 delivered (not "undelivered"), 3 out for delivery, 1 only manifested/booked/pickup, else 2 in transit.
export function stageOf(text) {
  const t = str(text).toLowerCase();
  if (/delivered/.test(t) && !/(not|un)[ -]?delivered/.test(t)) return 4;
  if (/out for delivery/.test(t)) return 3;
  if (/manifest|booked|pick[ -]?up/.test(t)) return 1;
  return 2;
}

function etaOf(text) {
  const m = /(?:expected|estimated|eta)[^.\n]{0,40}?(\d{1,2})\s+([A-Za-z]{3})[a-z]*\.?,?\s+(\d{4})/i.exec(text);
  const at = m ? toEpoch(`${m[1]} ${m[2]} ${m[3]}`) : 0;
  return at ? new Date(at + IST).toISOString().slice(0, 10) : '';
}

// Table rows of cells: place, details, then date and time (any split).
function rowScans(html) {
  const out = [];
  for (const [row] of String(html).matchAll(/<tr[\s\S]*?<\/tr>/gi)) {
    const cells = [...row.matchAll(/<t[dh][^>]*>([\s\S]*?)<\/t[dh]>/gi)].map(([, c]) => clean(c));
    if (cells.length < 3 || /^location$/i.test(cells[0])) continue;
    out.push(scan(cells[0], cells[1], cells.slice(2).join(' ')));
  }
  return out;
}

function finish(events, text) {
  const list = events.filter((e) => e.text).sort((a, b) => b.at - a.at);
  return { events: list, eta: etaOf(text), stage: Math.max(0, ...list.map((e) => stageOf(e.text))) };
}

export function parseBlueDart(html) {
  return finish(rowScans(html), visibleText(html));
}

// Scan objects embedded as JSON (activity / sr-status-label, location, date), else table rows.
export function parseShiprocket(input) {
  const raw = str(input);
  const events = [];
  for (const [m] of raw.matchAll(/\{[^{}]*"(?:activity|sr-status-label)"[^{}]*\}/g)) {
    let o;
    try { o = JSON.parse(m); } catch { continue; }
    const text = clean(str(o.activity || o['sr-status-label']));
    if (text) events.push(scan(clean(str(o.location)), text, [o.date, o.time].filter(Boolean).join(' ')));
  }
  return finish(events.length ? events : rowScans(raw), visibleText(raw));
}

// Applies a parse to a parcel body. Stage only goes up; a failed read keeps the old scans and sets "trouble".
export function applyScan(old, found, now) {
  const next = { ...old };
  if (found.events?.length) {
    next.events = found.events;
    next.status = found.events[0].text;
    if (found.eta) next.eta = found.eta;
    delete next.trouble;
  } else {
    next.trouble = found.trouble || 'no scans';
  }
  if (found.stage > (old.stage || 0)) next.stage = found.stage;
  const before = { ...old };
  const after = { ...next };
  delete before.checked;
  delete after.checked;
  next.checked = now;
  return { body: next, changed: JSON.stringify(before) !== JSON.stringify(after) };
}

async function lastCheck(env, id) {
  try {
    const row = await env.DB.prepare('SELECT at FROM checks WHERE id = ?').bind(id).first();
    return row ? row.at : 0;
  } catch { return 0; }
}

async function remember(env, id, at) {
  await env.DB.prepare('INSERT INTO checks (id, at) VALUES (?, ?) ON CONFLICT(id) DO UPDATE SET at = excluded.at')
    .bind(id, at).run().catch(() => {});
}

function refreshable(row) {
  if (row.kind !== 'parcel' || row.deleted) return false;
  const body = parse(row.body);
  const u = safeUrl(body.url);
  return !body.arrived && !!u && u.protocol === 'https:' && PARCEL_HOSTS.has(u.hostname);
}

async function refreshParcel(env, row, now) {
  if (!refreshable(row)) return 'skipped';
  const body = parse(row.body);
  if (now - (await lastCheck(env, row.id)) < CHECK_GAP) return 'recent';
  await remember(env, row.id, now);
  let found;
  try {
    const res = await fetchVia(body.url, (h) => PARCEL_HOSTS.has(h));
    found = res && res.ok
      ? (safeUrl(body.url).hostname === 'kn.shiprocket.co' ? parseShiprocket : parseBlueDart)(await res.text())
      : { events: [], trouble: 'page unavailable' };
  } catch {
    found = { events: [], trouble: 'page unreadable' };
  }
  const { body: next, changed } = applyScan(body, found, now);
  if (changed) {
    await env.DB.prepare('UPDATE items SET body = ?, updated_at = ? WHERE id = ?')
      .bind(JSON.stringify(next), now, row.id).run();
  }
  return changed ? 'changed' : 'checked';
}

// Checks one parcel (id given) or every parcel. Returns [{id, status}].
async function refreshRows(env, id) {
  const now = Date.now();
  const sql = 'SELECT id, kind, body, deleted, updated_at FROM items WHERE ';
  const rows = id
    ? [await env.DB.prepare(sql + 'id = ?').bind(id).first()].filter(Boolean)
    : (await env.DB.prepare(sql + "kind = 'parcel' AND deleted = 0").all()).results;
  const results = [];
  for (const row of rows) results.push({ id: row.id, status: await refreshParcel(env, row, now) });
  return results;
}

async function refresh(request, env) {
  const body = await request.json().catch(() => ({}));
  const id = typeof body.id === 'string' ? body.id : '';
  return json({ results: await refreshRows(env, id) });
}

// ---- Been trip attachments: copy each new PDF into FILES and add a block row for it ----

const safe = (s) => str(s).replace(/[^A-Za-z0-9._-]+/g, '-').slice(0, 100) || 'x';

async function syncBeen(env) {
  if (!env.BEEN_DB || !env.BEEN_FILES) return;
  const { results: links } = await env.DB.prepare("SELECT id, body FROM items WHERE kind = 'link' AND deleted = 0").all();
  for (const link of links) {
    const b = parse(link.body);
    if (!b.trip || !b.page) continue;
    try {
      const { results } = await env.BEEN_DB.prepare(
        `SELECT ${BEEN.id} AS id, ${BEEN.name} AS name, ${BEEN.key} AS key FROM ${BEEN.table} ` +
        `WHERE ${BEEN.trip} = ? AND lower(${BEEN.mime}) = 'application/pdf'`,
      ).bind(str(b.trip)).all();
      for (const a of results) {
        const blockId = 'been-' + safe(a.id);
        if (await env.DB.prepare('SELECT 1 FROM items WHERE id = ?').bind(blockId).first()) continue;
        const file = blockId + '-' + safe(a.name);
        if (!(await env.FILES.head(file))) {
          const obj = await env.BEEN_FILES.get(a.key);
          if (!obj) continue;
          await env.FILES.put(file, obj.body, { httpMetadata: { contentType: 'application/pdf' } });
        }
        await env.DB.prepare(
          "INSERT OR IGNORE INTO items (id, kind, parent, ord, title, body, updated_at) VALUES (?, 'block', ?, 0, '', ?, ?)",
        ).bind(blockId, str(b.page), JSON.stringify({ type: 'pdf', file, name: str(a.name), tab: b.tab || '' }), Date.now()).run();
      }
    } catch (e) {
      console.error(e);
    }
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    try {
      if (url.pathname === '/v1/register' && request.method === 'POST') return await register(request, env);
      const dev = await device(request, env);
      if (!dev) return json({ error: 'not approved' }, 401);
      if (!permits(dev.scope, url.pathname, url.searchParams.get('type'))) return json({ error: 'forbidden' }, 403);
      if (url.pathname === '/v1/items' && request.method === 'GET') return await pull(url, env, dev.scope);
      if (url.pathname === '/v1/items' && request.method === 'POST') return await push(request, env, dev.scope);
      if (url.pathname.startsWith('/v1/files/')) return await files(request, env, url.pathname.slice('/v1/files/'.length));
      if (url.pathname === '/v1/find' && request.method === 'GET') return await find(url);
      if (url.pathname === '/v1/art' && request.method === 'GET') return await art(url);
      if (url.pathname === '/v1/refresh' && request.method === 'POST') return await refresh(request, env);
      return json({ error: 'not found' }, 404);
    } catch (e) {
      console.error(e);
      return json({ error: 'server error' }, 500);
    }
  },

  async scheduled(event, env) {
    await refreshRows(env, '').catch((e) => console.error(e));
    await syncBeen(env).catch((e) => console.error(e));
  },
};
