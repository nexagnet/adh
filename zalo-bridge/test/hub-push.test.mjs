import test from 'node:test';
import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import { createServer } from 'node:http';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { HubPusher, hubSignature } from '../src/hub-push.mjs';
import { loadConfig } from '../src/config.mjs';
import { setup, loginAndListen, makeEnv, KEY, T0 } from './helpers.mjs';

const SECRET = 'bi-mat-gia-chi-de-chay-thu-0123456789';
const key = Buffer.from(KEY, 'hex');
const wait = async (ok) => {
  for (let i = 0; i < 300 && !ok(); i++) await new Promise((r) => setTimeout(r, 5));
  assert.ok(ok(), 'chờ quá lâu');
};

/** Hub giả: trả lần lượt các mã trong {@code codes}, hết thì 200. */
function fakeHub(codes = []) {
  const calls = [];
  const fetchFn = async (url, o) => {
    calls.push({ url, ...o, json: JSON.parse(o.body) });
    const c = codes.shift() ?? 200;
    if (c === 'NET') throw new TypeError('đứt mạng');
    return { status: typeof c === 'function' ? c(calls.at(-1).json) : c, body: null };
  };
  return { calls, fetchFn };
}
const pusher = (fetchFn, extra = {}) => new HubPusher({ url: 'http://hub:8082/', secret: SECRET, account: 'zalo-1', retryMs: [5], fetchFn, now: () => T0, ...extra });

test('đẩy đúng khuôn và chữ ký của hub', async () => {
  const h = fakeHub();
  const p = pusher(h.fetchFn);
  p.push({ id: '9001', uid: '777', text: 'Chào shop' });
  await wait(() => p.items.length === 0);
  const [c] = h.calls;
  assert.equal(c.url, 'http://hub:8082/api/ingest/messages');
  assert.equal(c.redirect, 'error');
  assert.deepEqual(c.json, {
    account: { platform: 'zalo', key: 'zalo-1' },
    messages: [{ externalId: '9001', from: { externalId: '777' }, direction: 'in', kind: 'text', text: 'Chào shop', sentAt: new Date(T0).toISOString() }],
  });
  const ts = c.headers['x-hub-timestamp'];
  assert.equal(ts, String(T0 / 1000));
  assert.equal(c.headers['x-hub-signature'], createHmac('sha256', SECRET).update(`${ts}.${c.body}`).digest('hex'));
  assert.equal(hubSignature(SECRET, ts, c.body), c.headers['x-hub-signature']);
});

test('hub lỗi, từ chối khóa hay đứt mạng thì giữ tin và thử lại, không mất và không đảo thứ tự', async () => {
  const h = fakeHub([503, 'NET', 401, 404]);
  const logs = [];
  const p = pusher(h.fetchFn, { log: (m) => logs.push(m) });
  p.push({ id: '1', uid: '777', text: 'nội dung riêng tư một' });
  p.push({ id: '2', uid: '777', text: 'nội dung riêng tư hai' });
  await wait(() => p.items.length === 0);
  assert.equal(h.calls.length, 5);
  assert.deepEqual(h.calls.at(-1).json.messages.map((m) => m.externalId), ['1', '2']);
  assert.ok(!/riêng tư|777|bi-mat/.test(logs.join('\n')), 'log không có nội dung, mã Zalo hay khóa');
});

test('một tin hub không nhận chỉ bị bỏ riêng nó, các tin khác vẫn tới', async () => {
  const bad = (j) => (j.messages.some((m) => m.externalId === '3') ? 400 : 200);
  const h = fakeHub(Array(20).fill(bad));
  const p = pusher(h.fetchFn);
  for (let i = 1; i <= 5; i++) p.push({ id: String(i), uid: '777', text: 'x' });
  await wait(() => p.items.length === 0);
  const got = h.calls.filter((c) => bad(c.json) === 200).flatMap((c) => c.json.messages.map((m) => m.externalId));
  assert.deepEqual(got, ['1', '2', '4', '5']);
});

test('hàng chờ có trần, ghi đĩa đã mã hóa và khởi động lại vẫn còn tin', async () => {
  const dir = mkdtempSync(path.join(tmpdir(), 'hub-'));
  try {
    const file = path.join(dir, 'hub-outbox.enc');
    const down = async () => ({ status: 503, body: null });
    const p = pusher(down, { file, key, max: 3, retryMs: [60000] });
    for (let i = 1; i <= 5; i++) p.push({ id: String(i), uid: '777', text: `tin riêng ${i}` });
    p.stop();
    assert.deepEqual(p.items.map((e) => e.id), ['3', '4', '5']);
    assert.ok(!/tin riêng|777/.test(readFileSync(file, 'utf8')));
    const h = fakeHub();
    const again = pusher(h.fetchFn, { file, key });
    again.start();
    await wait(() => again.items.length === 0);
    assert.deepEqual(h.calls[0].json.messages.map((m) => m.text), ['tin riêng 3', 'tin riêng 4', 'tin riêng 5']);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('chạy qua HTTP thật và không theo chuyển hướng', async () => {
  let hits = 0;
  const srv = createServer((q, r) => { hits += 1; r.writeHead(302, { location: '/khac' }).end(); });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const p = new HubPusher({ url: `http://127.0.0.1:${srv.address().port}`, secret: SECRET, account: 'zalo-1', retryMs: [60000] });
  p.push({ id: '1', uid: '777', text: 'x' });
  await wait(() => p.failures === 1);
  p.stop();
  srv.close();
  assert.equal(hits, 1);
  assert.equal(p.items.length, 1);
});

test('cầu nối chỉ chuyển tin của người đã được mời, giữ nguyên tin cho Adh; hub lỗi không ảnh hưởng', async () => {
  const c = setup({ env: { BRIDGE_INBOX_ENABLED: 'true' } });
  try {
    c.bridge.msgLedger.markSent('INVITE', '777');
    const h = fakeHub(['NET', 'NET', 'NET']);
    c.bridge.hub = pusher(h.fetchFn, { retryMs: [60000] });
    await loginAndListen(c);
    c.adapter.handlers.onMessage('555', 'người lạ', { msgId: '1', cliMsgId: '1' });
    c.adapter.handlers.onMessage('777', ' alo shop ', { msgId: '42', cliMsgId: '43' });
    c.adapter.handlers.onMessage('777', 'không có mã tin');
    assert.deepEqual(c.bridge.inboxMessages(0).map((m) => m.text), ['alo shop', 'không có mã tin']);
    assert.deepEqual(c.bridge.hub.items.map((e) => e.text), ['alo shop', 'không có mã tin']);
    assert.equal(c.bridge.hub.items[0].id, '42');
    assert.match(c.bridge.hub.items[1].id, /^seq-\d+$/);
    // Adh đọc và xác nhận xong thì bản sao vẫn còn chờ hub
    c.bridge.inboxMessages(c.bridge.inbox.last);
    assert.equal(c.bridge.hub.items.length, 2);
    c.bridge.hub.stop();
  } finally {
    c.cleanup();
  }
});

test('tin chính tài khoản gửi (điện thoại hay cầu nối): chỉ sang hub, chỉ khách đã mời, không vào bộ đệm của Adh', async () => {
  const c = setup({ env: { BRIDGE_INBOX_ENABLED: 'true' } });
  try {
    c.bridge.msgLedger.markSent('INVITE', '777');
    const h = fakeHub([200]);
    c.bridge.hub = pusher(h.fetchFn);
    await loginAndListen(c);
    const self = c.adapter.handlers.onSelfMessage;
    self('555', 'mẹ nhắn người quen', '1');
    self('777', 'thiếu mã tin', undefined);
    self('777', '  ', '2');
    c.bridge.friendLedger.markSent('FRIEND_TEXT', 'Bấm Đồng ý kết bạn ạ.');
    self('777', 'Bấm Đồng ý  kết bạn ạ. ', '9');
    self('777', ' dạ còn ạ ', '3');
    c.bridge.lastInvite = { uid: '888', at: 0 };
    self('888', 'Tin 1 báo lại sớm', '4');
    assert.equal(c.bridge.inboxMessages(0).length, 0);
    assert.deepEqual(c.bridge.hub.items.map((e) => [e.id, e.text, e.out]), [['3', 'dạ còn ạ', true], ['4', 'Tin 1 báo lại sớm', true]]);
    await wait(() => c.bridge.hub.items.length === 0);
    const m = JSON.parse(h.calls[0].body).messages[0];
    assert.deepEqual([m.direction, m.to, m.from], ['out', { externalId: '777' }, undefined]);
    c.bridge.trip('STOP');
    self('777', 'phiên nghe cũ', '5');
    assert.equal(c.bridge.hub.items.length, 0);
    c.bridge.hub.stop();
  } finally {
    c.cleanup();
  }
});

test('không có hộp thư chung hoặc không đọc tin riêng thì không nghe tin tự gửi', async () => {
  for (const [inbox, hub] of [['true', false], ['false', true]]) {
    const c = setup({ env: { BRIDGE_INBOX_ENABLED: inbox } });
    try {
      if (hub) c.bridge.hub = pusher(fakeHub([200]).fetchFn);
      await loginAndListen(c);
      assert.equal(c.adapter.handlers.onSelfMessage, undefined);
    } finally {
      c.cleanup();
    }
  }
});

test('hàng chờ tràn thì bỏ tin gửi đi trước, giữ tin khách', () => {
  const p = pusher(fakeHub([]).fetchFn, { max: 2 });
  p.push({ id: '1', uid: '7', text: 'khách' });
  p.push({ id: '2', uid: '7', text: 'shop', out: true });
  p.push({ id: '3', uid: '7', text: 'khách' });
  assert.deepEqual(p.items.map((e) => e.id), ['1', '3']);
  p.push({ id: '4', uid: '7', text: 'khách' });
  assert.deepEqual(p.items.map((e) => e.id), ['3', '4']);
  p.stop();
});

test('mặc định tắt; khai báo sai thì chỉ phần này tắt, cầu nối vẫn chạy', () => {
  const cfg = (e) => loadConfig(makeEnv('/tmp/x', e));
  const ok = { BRIDGE_HUB_URL: 'http://hub:8082', BRIDGE_HUB_SECRET: SECRET, BRIDGE_HUB_ACCOUNT: 'zalo-1' };
  assert.equal(cfg({}).hub, null);
  assert.equal(cfg({}).hubProblem, null);
  assert.equal(cfg(ok).hub.account, 'zalo-1');
  assert.ok(cfg({ ...ok, BRIDGE_HUB_URL: 'https://hub.example.com' }).hub);
  for (const bad of [
    { BRIDGE_HUB_URL: 'http://hub.example.com' }, { BRIDGE_HUB_URL: 'http://10.0.0.5' }, { BRIDGE_HUB_URL: 'http://[2001:db8::1]' }, { BRIDGE_HUB_URL: 'abc' },
    { BRIDGE_HUB_URL: 'https://a:b@hub.example.com' }, { BRIDGE_HUB_SECRET: 'ngan' }, { BRIDGE_HUB_ACCOUNT: '' }, { BRIDGE_HUB_ACCOUNT: '1234567890123' },
  ]) {
    const c = cfg({ ...ok, ...bad });
    assert.equal(c.hub, null, JSON.stringify(bad));
    assert.ok(c.hubProblem && !c.hubProblem.includes(SECRET));
  }
});

test('bộ điều hợp thật: tin chữ riêng tự gửi đi đường riêng; nhóm, ảnh và khi tắt thì bỏ', async () => {
  const { EventEmitter } = await import('node:events');
  const { ZcaAdapter } = await import('../src/zca-adapter.mjs');
  const run = (extra) => {
    const a = new ZcaAdapter();
    const listener = Object.assign(new EventEmitter(), { start() {} });
    a.api = { listener };
    const got = [];
    a.listen({ onConnected() {}, onFriendAdd() {}, onDisconnected() {}, onMessage: (uid, text) => got.push(['khách', uid, text]), ...extra(got) });
    const msg = (type, isSelf, content) => listener.emit('message', { type, isSelf, threadId: '777', data: { content, msgId: '9' } });
    msg(0, true, 'mẹ trả lời');
    msg(0, true, { href: 'ảnh' });
    msg(1, true, 'trong nhóm');
    msg(0, false, 'khách hỏi');
    return [listener.selfListen, got];
  };
  assert.deepEqual(run((got) => ({ onSelfMessage: (uid, text, id) => got.push(['shop', uid, text, id]) })), [true, [['shop', '777', 'mẹ trả lời', '9'], ['khách', '777', 'khách hỏi']]]);
  assert.deepEqual(run(() => ({})), [false, [['khách', '777', 'khách hỏi']]]);
});
