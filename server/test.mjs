// Run: node --test server/test.mjs   (all samples are made up)
import test from 'node:test';
import assert from 'node:assert/strict';
import { parseBlueDart, parseShiprocket, applyScan, permits, pushable, merge, stageOf } from './worker.js';

test('Blue Dart table: scans newest first, IST times, stage, eta', () => {
  const html = `<table>
    <tr><th>Location</th><th>Details</th><th>Date</th><th>Time</th></tr>
    <tr><td>Sample City</td><td>Out for delivery</td><td>31 Dec 2026</td><td>09:54 AM</td></tr>
    <tr><td>Sample Hub</td><td>Shipment picked up</td><td>30 Dec 2026</td><td>06:10 PM</td></tr>
  </table><p>Expected delivery by 2 Jan 2027</p>`;
  const r = parseBlueDart(html);
  assert.equal(r.events.length, 2);
  assert.equal(r.events[0].text, 'Out for delivery');
  assert.equal(r.events[0].place, 'Sample City');
  assert.equal(r.events[0].when, '31 Dec, 9:54 AM');
  assert.equal(r.events[0].at, Date.UTC(2026, 11, 31, 4, 24));   // 09:54 IST is 04:24 UTC
  assert.ok(r.events[0].at > r.events[1].at);
  assert.equal(r.stage, 3);
  assert.equal(r.eta, '2027-01-02');
});

test('Blue Dart: no scans gives an empty list', () => {
  assert.deepEqual(parseBlueDart('<html><body>Nothing here</body></html>').events, []);
});

test('Shiprocket: embedded scan objects are read as JSON', () => {
  const html = `<script>var d = [{"activity":"DELIVERED","location":"Sample Town","date":"2026-12-30 14:05:00"},` +
    `{"activity":"Shipped","location":"Sample Hub","date":"2026-12-28 08:00:00"}];</script>`;
  const r = parseShiprocket(html);
  assert.equal(r.events.length, 2);
  assert.equal(r.events[0].text, 'DELIVERED');
  assert.equal(r.events[0].at, Date.UTC(2026, 11, 30, 8, 35));   // 14:05 IST
  assert.equal(r.stage, 4);
});

test('Shiprocket: falls back to table rows when there is no JSON', () => {
  const r = parseShiprocket('<table><tr><td>Sample Hub</td><td>In transit</td><td>29 Dec 2026</td><td>10:00 AM</td></tr></table>');
  assert.equal(r.events[0].text, 'In transit');
  assert.equal(r.stage, 2);
});

test('stage: undelivered is not delivered, and manifested is stage 1', () => {
  assert.equal(stageOf('Delivered to recipient'), 4);
  assert.equal(stageOf('Undelivered, attempt failed'), 2);
  assert.equal(stageOf('Not delivered'), 2);
  assert.equal(stageOf('Shipment booked'), 1);
  assert.equal(stageOf('Out for delivery'), 3);
});

test('applyScan never lowers stage, keeps scans on a failed read, and sets trouble', () => {
  const old = { stage: 3, events: [{ text: 'Out for delivery' }], status: 'Out for delivery' };
  const failed = applyScan(old, { events: [], trouble: 'page unavailable' }, 1000);
  assert.equal(failed.body.stage, 3);
  assert.deepEqual(failed.body.events, old.events);
  assert.equal(failed.body.trouble, 'page unavailable');
  assert.equal(failed.body.checked, 1000);
  assert.equal(failed.changed, true);

  const lower = applyScan(old, { events: [{ text: 'Booked' }], stage: 1 }, 2000);
  assert.equal(lower.body.stage, 3);
  assert.equal(lower.body.status, 'Booked');
});

test('applyScan reports no change when nothing but checked differs', () => {
  const old = { stage: 2, events: [{ text: 'In transit' }], status: 'In transit', checked: 5 };
  const same = applyScan(old, { events: [{ text: 'In transit' }], stage: 2 }, 9);
  assert.equal(same.changed, false);
  assert.equal(same.body.checked, 9);
});

test('scope: watch devices reach only watch, find watch, and art', () => {
  assert.equal(permits('all', '/v1/files/x', null), true);
  assert.equal(permits('all', '/v1/refresh', null), true);
  assert.equal(permits('watch', '/v1/items', null), true);
  assert.equal(permits('watch', '/v1/art', null), true);
  assert.equal(permits('watch', '/v1/find', 'watch'), true);
  assert.equal(permits('watch', '/v1/find', 'book'), false);
  assert.equal(permits('watch', '/v1/refresh', null), false);
  assert.equal(permits('watch', '/v1/files/x', null), false);
});

test('scope: watch pushes ignore other kinds and rows of another kind', () => {
  assert.equal(pushable('watch', 'parcel', null), false);
  assert.equal(pushable('watch', 'watch', null), true);
  assert.equal(pushable('watch', 'watch', { kind: 'book' }), false);
  assert.equal(pushable('all', 'parcel', { kind: 'watch' }), true);
});

test('merge: block groups merge line ticks, newer name wins', () => {
  const body = (lines, name) => JSON.stringify({ type: 'groups', groups: [{ id: 'g', name, lines }] });
  const old = { id: 'b', kind: 'block', updated_at: 1, deleted: 0,
    body: body([{ id: 'l1', text: 'Sample item', done: false, at: 1 }], 'Old name') };
  const incoming = { id: 'b', kind: 'block', updated_at: 2, deleted: 0,
    body: body([{ id: 'l1', text: 'Sample item', done: false, at: 1 }, { id: 'l2', text: 'New', done: false, at: 0 }], 'New name') };
  const out = JSON.parse(merge(old, incoming).body);
  assert.equal(out.groups[0].name, 'New name');
  assert.equal(out.groups[0].lines.length, 2);
  const tick = { id: 'b', kind: 'block', updated_at: 1, deleted: 0,
    body: body([{ id: 'l1', text: 'Sample item', done: true, at: 5 }], 'N') };
  const older = { id: 'b', kind: 'block', updated_at: 3, deleted: 0,
    body: body([{ id: 'l1', text: 'Sample item', done: false, at: 2 }], 'N') };
  assert.equal(JSON.parse(merge(tick, older).body).groups[0].lines[0].done, true);
});
