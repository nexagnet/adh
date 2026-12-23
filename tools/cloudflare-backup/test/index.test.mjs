import test from 'node:test';
import assert from 'node:assert/strict';
import { handleRequest, runChecks } from '../src/index.mjs';

function fakeBucket() {
  const m = new Map();
  return {
    m,
    async put(k, v, o) { m.set(k, { v: typeof v === 'string' ? v : new TextDecoder().decode(v), uploaded: new Date(), size: v.byteLength ?? v.length, o }); },
    async get(k) { const e = m.get(k); return e ? { text: async () => e.v } : null; },
    async delete(k) { m.delete(k); },
    async list({ prefix }) {
      return { truncated: false, objects: [...m].filter(([k]) => k.startsWith(prefix)).map(([key, e]) => ({ key, size: e.size, uploaded: e.uploaded })) };
    },
  };
}
const TOKEN = 'x'.repeat(32);
const env = () => ({ UPLOAD_TOKEN: TOKEN, BACKUP: fakeBucket(), MAX_BYTES: '1000', MAX_AGE_HOURS: '30', RETENTION_DAYS: '30', MIN_KEEP: '2', HEALTH_URL: 'https://adh.test/login' });
const put = (name, body, token = TOKEN) => new Request(`https://x/upload/${name}`, { method: 'PUT', headers: { authorization: `Bearer ${token}`, 'content-length': String(body.length) }, body });
const NAME = 'adh-20261223-031701.sql.gz.age';

test('khong token thi bi tu choi', async () => {
  assert.equal((await handleRequest(put(NAME, 'age-encryption.org/v1\nabc', 'sai'), env())).status, 401);
});
test('chap nhan tep age hop le', async () => {
  const e = env();
  const r = await handleRequest(put(NAME, 'age-encryption.org/v1\nabc'), e);
  assert.equal(r.status, 200);
  assert.ok(e.BACKUP.m.has(NAME));
});
test('tu choi ban chua ma hoa va ten sai', async () => {
  const e = env();
  assert.equal((await handleRequest(put(NAME, '\x1f\x8bplain-gzip-data-here'), e)).status, 422);
  assert.equal((await handleRequest(put('adh-x.sql.gz', 'age-encryption.org/v1\nabc'), e)).status, 400);
  assert.equal(e.BACKUP.m.size, 0);
});
test('kiem tra bao loi khi chua co ban sao luu va khi adh hong', async () => {
  const e = env();
  const s = await runChecks(e, new Date(), async () => new Response('', { status: 502 }));
  assert.equal(s.ok, false);
  assert.equal(s.problems.length, 2);
});
test('on khi co ban moi va adh tra 302; ban cu bi don nhung giu toi thieu', async () => {
  const e = env();
  const now = new Date('2026-12-23T10:00:00Z');
  for (const [k, d] of [['adh-20261101-031701.sql.gz.age', '2026-11-01'], ['adh-20261102-031701.sql.gz.age', '2026-11-02'], ['adh-20261103-031701.sql.gz.age', '2026-11-03'], ['adh-20261223-031701.sql.gz.age', '2026-12-23T03:17:00Z']]) {
    await e.BACKUP.put(k, 'age-encryption.org/v1');
    e.BACKUP.m.get(k).uploaded = new Date(d);
  }
  const s = await runChecks(e, now, async () => new Response('', { status: 302 }));
  assert.equal(s.ok, true);
  assert.deepEqual(s.deleted.sort(), ['adh-20261101-031701.sql.gz.age', 'adh-20261102-031701.sql.gz.age']);
  assert.ok(e.BACKUP.m.has('adh-20261223-031701.sql.gz.age'));
});
test('hub ngung sao luu van bi bao du adh co ban moi', async () => {
  const e = { ...env(), PROJECTS: 'adh,hub' };
  assert.equal((await handleRequest(put('hub-20261223-031701.sql.gz.age', 'age-encryption.org/v1\nabc'), e)).status, 200);
  assert.equal((await handleRequest(put('lo-20261223-031701.sql.gz.age', 'age-encryption.org/v1\nabc'), e)).status, 400);
  await e.BACKUP.put(NAME, 'age-encryption.org/v1');
  const fetchFn = async () => new Response('', { status: 302 });
  assert.equal((await runChecks(e, new Date(), fetchFn)).ok, true);
  e.BACKUP.m.get('hub-20261223-031701.sql.gz.age').uploaded = new Date(Date.now() - 40 * 3600e3);
  const s = await runChecks(e, new Date(), fetchFn);
  assert.equal(s.problems.length, 1);
  assert.match(s.problems[0], /hub/);
});

test('kenh tu choi thi khong tinh la da bao, gio sau gui lai; loi khong lo dia chi kenh', async () => {
  const HOOK = 'https://ntfy.test/kenh-bi-mat';
  const e = { ...env(), ALERT_WEBHOOK_URL: HOOK };
  await e.BACKUP.put(NAME, 'age-encryption.org/v1');
  let site = 530;
  let hook = 429;
  const posts = [];
  const fetchFn = async (url, o) => {
    if (url !== HOOK) return new Response(null, { status: site });
    assert.equal(o.redirect, 'manual');
    posts.push(o.body);
    if (hook === 0) throw new TypeError(`fetch ${HOOK} failed`);
    return new Response(null, { status: hook });
  };
  const t0 = Date.now();
  const run = (h) => runChecks(e, new Date(t0 + h * 3600e3), fetchFn, async () => {});

  let s = await run(0);
  assert.equal(posts.length, 3, '429 thử lại');
  assert.match(s.alertError, /HTTP 429/);
  assert.equal(s.lastAlertAt, null);
  hook = 301;
  s = await run(1);
  assert.equal(posts.length, 4, 'chuyển hướng là cấu hình sai, không thử lại ngay');
  assert.match(s.alertError, /HTTP 301/);
  hook = 0;
  s = await run(2);
  assert.equal(posts.length, 7);
  assert.ok(!JSON.stringify(s).includes('ntfy.test'));
  hook = 200;
  s = await run(3);
  assert.equal(posts.length, 8);
  assert.equal(s.alertError, undefined);
  assert.equal(s.lastAlertAt, new Date(t0 + 3 * 3600e3).toISOString());
  await run(4);
  assert.equal(posts.length, 8, 'đã báo thì im 6 giờ');

  site = 200;
  hook = 403;
  await run(5);
  hook = 200;
  s = await run(6);
  assert.deepEqual(posts.slice(8), ['adh da on tro lai.', 'adh da on tro lai.'], 'tin hồi phục cũng gửi bù');
  assert.equal(s.alertPending, undefined);
  await run(7);
  assert.equal(posts.length, 10);
});

test('hub giu mot ban moi thang trong mot nam; adh thi khong', async () => {
  const e = { ...env(), PROJECTS: 'adh,hub', MONTHLY_PROJECTS: 'hub', MONTHLY_DAYS: '365' };
  const days = ['20251115', '20251220', '20260801', '20260802', '20260901', '20261222', '20261223'];
  for (const p of ['adh', 'hub']) for (const d of days) {
    const k = `${p}-${d}-031701.sql.gz.age`;
    await e.BACKUP.put(k, 'age-encryption.org/v1');
    e.BACKUP.m.get(k).uploaded = new Date(`${d.slice(0, 4)}-${d.slice(4, 6)}-${d.slice(6)}T03:17:00Z`);
  }
  await runChecks(e, new Date('2026-12-23T10:00:00Z'), async () => new Response('', { status: 302 }));
  const left = (p) => [...e.BACKUP.m.keys()].filter((k) => k.startsWith(`${p}-`)).map((k) => k.slice(4, 12)).sort();
  assert.deepEqual(left('hub'), ['20260801', '20260901', '20261222', '20261223']);
  assert.deepEqual(left('adh'), ['20261222', '20261223']);
});
