import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { existsSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { downloadBatch, openChannel, readConversations, readTexts, syncFromPhone } from '../src/phone-sync.mjs';
import { PhoneSyncRunner } from '../src/phone-sync-runner.mjs';
import { loadZproto } from '../src/zproto.mjs';
import { hubSignature } from '../src/hub-push.mjs';
import { loadConfig } from '../src/config.mjs';
import { setup, loginAndListen, makeEnv, flush } from './helpers.mjs';

const T = Date.parse('2026-12-20T03:00:00Z');
const DAY = 24 * 3600 * 1000;

// ---------- đóng vai điện thoại: viết protobuf, gói tin ----------
const vi = (v) => {
  let r = BigInt(v);
  const b = [];
  do {
    let x = Number(r & 0x7fn);
    r >>= 7n;
    if (r > 0n) x |= 0x80;
    b.push(x);
  } while (r > 0n);
  return b;
};
const V = (n, v) => [...vi(n << 3), ...vi(v)];
const B = (n, v) => [...vi((n << 3) | 2), ...vi(v.length), ...v];
const S = (n, s) => B(n, [...Buffer.from(s)]);
const convs = (list) => Buffer.from([...V(1, 1), ...list.flatMap(([id, type, ts]) => B(2, [...S(1, id), ...V(2, type), ...V(4, ts), ...S(5, '9')]))]);
const msg = (o) => B(2, [...S(1, o.from), ...V(2, 77), ...V(4, o.type ?? 0), ...V(5, o.ts ?? T), ...S(6, o.id), ...S(7, o.text ?? ''), ...(o.rtf ? B(8, B(1, [...S(3, 'rtf'), ...S(5, o.rtf)])) : [])]);
const msgs = (parts) => Buffer.from([...V(1, 1), ...Object.entries(parts).flatMap(([id, list]) => B(2, [...S(1, id), ...list.flatMap(msg)]))]);
const file = (...chunks) => Buffer.concat(chunks.flatMap((c) => {
  const n = Buffer.alloc(4);
  n.writeUInt32LE(c.length);
  return [n, Buffer.from(c)];
}));

/** Mã hóa giả: thư viện thật không nằm trong repo; test "bản thật" ở cuối tệp chạy khi có ZPROTO_WASM. */
const fakeZproto = {
  generateKeyPair: () => ({ publicKey: Buffer.from('cong'), privateKey: Buffer.from('rieng') }),
  decryptMetadata: ({ ciphertext }) => ({ plaintext: ciphertext, sessionRecord: Buffer.from('khoa') }),
  decryptMessage: (c, r) => {
    assert.equal(r.toString(), 'khoa');
    return c;
  },
};
const pack = (p) => zlib.zstdCompressSync(p);

/** Kết nối nghe giả: đọc lệnh gửi đi, gửi khung về đúng dạng của Zalo. */
class FakeListener {
  constructor(onCmd) {
    const em = new EventEmitter();
    this.ws = { addEventListener: (n, f) => em.on(n, f), removeEventListener: (n, f) => em.off(n, f) };
    this.em = em;
    this.sent = [];
    this.onCmd = onCmd;
  }

  sendWs(p, id) {
    assert.equal(id, false);
    this.sent.push(p);
    queueMicrotask(() => this.onCmd(p, this));
  }

  frame(cmd, body, encrypt = 0) {
    const h = Buffer.from([1, 0, 0, 0]);
    h.writeUInt16LE(cmd, 1);
    const raw = JSON.stringify(body);
    const data = encrypt === 1 ? zlib.deflateSync(raw).toString('base64') : raw;
    this.em.emit('message', { data: Buffer.concat([h, Buffer.from(JSON.stringify({ encrypt, data }))]) });
  }

  reply(p, code = 0) {
    this.frame(p.cmd, { error_code: 0, data: JSON.stringify({ reqId: p.data.reqId, error_code: code }) }, 1);
  }

  event(act, data) {
    this.frame(601, { data: { controls: [{ content: { act_type: 'other', act, data } }, { content: { act_type: 'transfer_sync2', act, data: JSON.stringify(data) } }] } });
  }
}

/** Điện thoại giả: người dùng bấm đồng ý rồi tải lên các gói của phiên thứ i. */
function phone(sessions, { files = new Map() } = {}) {
  let n = 0;
  const listener = new FakeListener((p, l) => {
    l.reply(p);
    if (p.cmd !== 590) return;
    const { syncId } = p.data.data;
    const batches = sessions[n++];
    l.event('transfer_status', { status: 3 });
    l.event('transfer_status', { status: 4 });
    // gói tới ngược thứ tự: phải xử lý đúng thứ tự vì gói đầu mang khóa
    batches.map((b, idx) => ({ b, idx })).reverse().forEach(({ b, idx }) => {
      const url = `https://f1.zdn.vn/${n}/${idx}`;
      files.set(url, file(b));
      l.event('upload_batch', { syncId, idx, isLast: idx === batches.length - 1, msgUrl: url, batchType: idx === 0 ? 2 : 1 });
    });
  });
  return { listener, download: async (url) => files.get(url) };
}
const run = (p, extra = {}) => {
  const got = [];
  const statuses = [];
  const promise = syncFromPhone({
    channel: openChannel(p.listener), zproto: fakeZproto, from: T - 90 * DAY, to: T + DAY, download: p.download,
    toUids: async (ids) => new Map(ids.filter((x) => x !== 'G4').map((x) => [x, x.replace('G', '10')])), allowed: (uid) => uid !== '103',
    onStatus: (s) => statuses.push(s), onMessages: async (m) => got.push(...m), ...extra,
  });
  return { promise, got, statuses };
};

test('đồng bộ: chỉ hỏi tin của khách đã mời, lấy cả hai chiều, chỉ tin chữ, gói tới ngược vẫn đúng', async () => {
  const p = phone([
    [pack(convs([['G1', 1, T], ['G2', 1, T - 200 * DAY], ['G3', 1, T], ['G4', 1, T], ['N1', 2, T]]))],
    [pack(msgs({ 'oneone/G1': [{ from: 'G1', id: '11', text: ' chào shop ' }] })),
      pack(msgs({
        'oneone/G1': [{ from: 'OWN', id: '12', text: 'dạ em nghe' }, { from: 'G1', id: '13', type: 3, text: 'anh' }, { from: 'G1', id: '14', text: 'x', rtf: 'chữ đậm' },
          { from: 'G1', id: '0', text: 'không mã' }, { from: 'G1', id: '15', text: 'quá cũ', ts: T - 91 * DAY }, { from: 'G1', id: '16', type: 36, text: 'thu hồi' }],
        'oneone/G3': [{ from: 'G3', id: '31', text: 'người chưa mời' }],
        'group/N1': [{ from: 'G1', id: '41', text: 'nhóm' }],
      }))],
  ]);
  const r = run(p);
  assert.deepEqual(await r.promise, { chats: 1, messages: 3 });
  assert.deepEqual(r.got.map((m) => [m.id, m.uid, m.text, m.own]), [['11', '101', 'chào shop', false], ['12', '101', 'dạ em nghe', true], ['14', '101', 'chữ đậm', false]]);
  const asks = p.listener.sent.filter((x) => x.cmd === 590).map((x) => x.data.data);
  assert.equal(asks.length, 2);
  assert.deepEqual(asks[1].req.queries.map((q) => q.partition), ['oneone/G1']);
  assert.equal(asks[0].deviceName, 'Hộp thư ADH');
  assert.notEqual(asks[0].syncId, asks[1].syncId);
  assert.deepEqual(p.listener.sent.filter((x) => x.cmd === 591).map((x) => x.data.data.reason), [1, 1], 'kết thúc phiên báo xong');
  assert.ok(r.statuses.includes('waiting_phone') && r.statuses.includes('receiving'));
});

test('mỗi lần hỏi tối đa 30 cuộc trò chuyện', async () => {
  const ids = Array.from({ length: 31 }, (_, i) => `G${500 + i}`);
  const p = phone([[pack(convs(ids.map((x) => [x, 1, T])))], [pack(msgs({}))], [pack(msgs({}))]]);
  assert.deepEqual(await run(p).promise, { chats: 31, messages: 0 });
  assert.deepEqual(p.listener.sent.filter((x) => x.cmd === 590).slice(1).map((x) => x.data.data.req.queries.length), [30, 1]);
});

test('Zalo từ chối, người bấm từ chối, điện thoại im lặng, mất kết nối: dừng, không hỏi lại', async () => {
  const cases = [
    [(p, l) => l.reply(p, 17), 'ZALO_TU_CHOI_17'],
    [(p, l) => { l.reply(p); if (p.cmd === 590) l.event('transfer_status', { status: 6 }); }, 'TU_CHOI'],
    [(p, l) => { l.reply(p); if (p.cmd === 590) l.event('transfer_status', { status: 3 }); }, 'HET_GIO_CHO_BAM'],
    [(p, l) => { l.reply(p); if (p.cmd === 590) l.event('transfer_status', { status: 4 }); }, 'DIEN_THOAI_IM_LANG'],
    [(p, l) => l.em.emit('close', {}), 'MAT_KET_NOI'],
    [(p, l) => { if (p.cmd === 590) l.event('upload_batch', { syncId: p.data.data.syncId, idx: 0, isLast: true, err: 5 }); }, 'DIEN_THOAI_BAO_LOI'],
  ];
  for (const [onCmd, code] of cases) {
    const listener = new FakeListener(onCmd);
    await assert.rejects(run({ listener }, { timeouts: { confirmMs: 40, batchMs: 40, idleMs: 40 } }).promise, { code });
    assert.equal(listener.sent.filter((x) => x.cmd === 590).length, 1);
  }
});

test('gói tin hỏng hoặc thiếu khóa thì báo lỗi, không treo', async () => {
  for (const bad of [Buffer.from([9, 0, 0, 0, 1]), file(Buffer.from('không phải zstd'))]) {
    const p = phone([[pack(convs([]))]]);
    await assert.rejects(run({ ...p, download: async () => bad }).promise, { code: 'GOI_TIN_LOI' });
  }
  assert.throws(() => readTexts(Buffer.from([0x12, 0x7f])));
  assert.deepEqual(readConversations(Buffer.alloc(0)), []);
});

test('chỉ tải gói từ máy chủ tệp của Zalo, https, có trần dung lượng', async () => {
  const never = async () => assert.fail('không được gọi mạng');
  for (const u of ['http://f1.zdn.vn/a', 'https://zdn.vn.evil.com/a', 'https://127.0.0.1/a', 'https://f1.zdn.vn:8443/a', 'https://a@f1.zdn.vn/a', 'x']) await assert.rejects(downloadBatch(u, never));
  const res = (chunks) => async (u, o) => {
    assert.equal(o.redirect, 'error');
    return { ok: true, body: chunks };
  };
  assert.equal((await downloadBatch('https://f1.zdn.vn/a', res([Buffer.from('ab'), Buffer.from('c')]))).toString(), 'abc');
  await assert.rejects(downloadBatch('https://f1.zdn.vn/a', res(Array(13).fill(Buffer.alloc(1024 * 1024)))), { code: 'GOI_QUA_LON' });
});

// ---------- nối với hub ----------
const SECRET = 'bi-mat-gia-chi-de-chay-thu-0123456789';
function runner({ answers = {}, ready = true, sync, wasm = true } = {}) {
  const dir = mkdtempSync(path.join(tmpdir(), 'ps-'));
  const wasmFile = path.join(dir, 'z.wasm');
  if (wasm) writeFileSync(wasmFile, 'x');
  const calls = [];
  const logs = [];
  const channel = { closed: false, close() { this.closed = true; } };
  const fetchFn = async (url, o) => {
    const p = url.split('/api/ingest/')[1];
    assert.equal(o.headers['x-hub-signature'], hubSignature(SECRET, o.headers['x-hub-timestamp'], o.body));
    calls.push([p, JSON.parse(o.body)]);
    const a = answers[p]?.shift?.();
    if (p === 'phone-sync/next') return { status: a ? 200 : 204, json: async () => a };
    return { status: a ?? 200 };
  };
  const r = new PhoneSyncRunner({
    url: 'https://hub', secret: SECRET, account: 'zalo-2', wasmFile, fetchFn, retryMs: [1, 1], load: async () => fakeZproto, now: () => T, log: (m) => logs.push(m), sync,
    bridge: { canPhoneSync: () => ready, invited: () => true, openPhoneSync: () => ({ channel, toUids: async () => new Map() }) },
  });
  return { r, calls, logs, channel };
}

test('chỉ chạy khi hub giao việc; đẩy tin hai chiều kèm cờ tin cũ, báo xong, đóng kênh', async () => {
  const c = runner({
    answers: { 'phone-sync/next': [{ id: 5, days: 400 }], messages: [503] },
    sync: async (o) => {
      assert.equal(o.from, T - 90 * DAY, 'không quá 90 ngày');
      o.onStatus('waiting_phone');
      o.onStatus('waiting_phone');
      await o.onMessages([{ id: '1', uid: '777', text: 'bí mật', at: T, own: false }, { id: '2', uid: '777', text: 'dạ', at: T, own: true }]);
      return { chats: 1, messages: 2 };
    },
  });
  await c.r.tick();
  const m = c.calls.filter(([p]) => p === 'messages');
  assert.equal(m.length, 2, 'hub lỗi 503 thì đẩy lại lô đó');
  assert.equal(m[1][1].history, true);
  assert.deepEqual(m[1][1].messages.map((x) => [x.direction, x.from?.externalId, x.to?.externalId]), [['in', '777', undefined], ['out', undefined, '777']]);
  const st = c.calls.filter(([p]) => p === 'phone-sync/status').map(([, b]) => [b.status, b.received, b.chats]);
  assert.deepEqual(st, [['waiting_phone', 0, undefined], ['done', 2, 1]]);
  assert.equal(c.channel.closed, true);
  assert.ok(!/777|bí mật/.test(c.logs.join()));
  await c.r.tick();
  assert.equal(c.calls.at(-1)[0], 'phone-sync/next', 'không có việc thì không làm gì');
});

test('bộ nối không nghe bình thường thì không nhận việc; thiếu thư viện hay lỗi thì báo hub và không tự chạy lại', async () => {
  const off = runner({ ready: false });
  await off.r.tick();
  assert.equal(off.calls.length, 0);
  const none = runner({ wasm: false, answers: { 'phone-sync/next': [{ id: 5, days: 90 }] } });
  await none.r.tick();
  assert.equal(none.calls.at(-1)[1].error, 'THIEU_THU_VIEN');
  let n = 0;
  const bad = runner({ answers: { 'phone-sync/next': [{ id: 5, days: 90 }] }, sync: async () => { n += 1; throw new Error('có dữ liệu riêng 777'); } });
  await bad.r.tick();
  assert.equal(bad.calls.at(-1)[1].error, 'LOI_LA');
  assert.equal(n, 1);
  assert.ok(!/777/.test(bad.logs.join() + JSON.stringify(bad.calls)));
  assert.equal(bad.channel.closed, true);
});

test('tắt mặc định; cầu dao hay dừng tay thì không đồng bộ', async () => {
  assert.equal(loadConfig(makeEnv('/tmp')).phoneSyncEnabled, false);
  assert.equal(loadConfig(makeEnv('/tmp', { BRIDGE_PHONE_SYNC_ENABLED: 'true' })).phoneSyncEnabled, true);
  const ctx = setup();
  await loginAndListen(ctx);
  assert.equal(ctx.bridge.canPhoneSync(), true);
  ctx.bridge.trip('STOP');
  await flush();
  assert.equal(ctx.bridge.canPhoneSync(), false);
  ctx.cleanup();
});

test('thư viện mã hóa sai bản thì từ chối', async () => {
  await assert.rejects(loadZproto(Buffer.from('giả')), /không đúng bản/);
});

const REAL = process.env.ZPROTO_WASM;
test('bản mã hóa thật: đọc được gói do phía điện thoại mã hóa', { skip: !REAL || !existsSync(REAL) }, async () => {
  const z = await loadZproto(readFileSync(REAL));
  const me = z.generateKeyPair();
  let n = 0;
  const files = new Map();
  const answers = [[convs([['G1', 1, T]])], [msgs({}), msgs({ 'oneone/G1': [{ from: 'G1', id: '11', text: 'xin chào ạ' }] })]];
  const listener = new FakeListener((p, l) => {
    l.reply(p);
    if (p.cmd !== 590) return;
    const d = p.data.data;
    let record;
    answers[n].forEach((payload, idx) => {
      const plain = pack(payload);
      let c;
      if (idx === 0) {
        const m = z.createMetadataCipher({ plaintext: plain, senderIdentity: me, receiverIdentityPublic: Buffer.from(d.ik, 'base64'), receiverEphemeralPublic: Buffer.from(d.ek, 'base64') });
        record = m.sessionRecord;
        c = m.ciphertext;
      } else c = z.encryptMessage(plain, record);
      files.set(`${n}/${idx}`, file(c));
      l.event('upload_batch', { syncId: d.syncId, idx, isLast: idx === answers[n].length - 1, msgUrl: `${n}/${idx}`, batchType: idx === 0 ? 2 : 1 });
    });
    n += 1;
  });
  const r = run({ listener, download: async (u) => files.get(u) }, { zproto: z });
  assert.deepEqual(await r.promise, { chats: 1, messages: 1 });
  assert.equal(r.got[0].text, 'xin chào ạ');
});
