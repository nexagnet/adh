// Test lớp AdhClient với máy chủ giả mô phỏng các trang adh (HTML dựng theo template thật).
import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { DOMParser } from 'linkedom';
import { AdhClient, wrongTrackingColumn } from '../lib/adh-client.js';
import { fmtVnDate } from '../lib/util.js';

globalThis.DOMParser = DOMParser;

// Hũ cookie đơn giản thay cho cookie của trình duyệt; theo chuyển hướng bằng tay để giữ cookie giữa các bước.
const realFetch = globalThis.fetch;
let jar = '';
globalThis.fetch = async (url, init = {}) => {
  let method = init.method || 'GET';
  let body = init.body;
  let cur = String(url);
  for (let hop = 0; hop < 8; hop++) {
    const headers = { ...(init.headers || {}) };
    if (jar) headers.cookie = jar;
    const r = await realFetch(cur, { method, headers, body, redirect: 'manual' });
    const sc = r.headers.get('set-cookie');
    if (sc) jar = sc.split(';')[0];
    if ([301, 302, 303].includes(r.status)) {
      cur = new URL(r.headers.get('location'), cur).toString();
      method = 'GET'; body = undefined;
      continue;
    }
    const text = await r.text();
    return { url: cur, status: r.status, ok: r.ok, text: async () => text };
  }
  throw new Error('quá nhiều chuyển hướng');
};

const page = (inner) => `<!DOCTYPE html><html><body><main>${inner}</main></body></html>`;
const calls = [];
const flags = { foreignAction: false, missingColumn: false, settleDone: false };

function readBody(req) {
  return new Promise((resolve) => { const c = []; req.on('data', (d) => c.push(d)); req.on('end', () => resolve(Buffer.concat(c))); });
}

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://x');
  const authed = /sid=1/.test(req.headers.cookie || '');
  const send = (html, status = 200) => { res.writeHead(status, { 'content-type': 'text/html; charset=utf-8' }); res.end(html); };
  const redirect = (to) => { res.writeHead(302, { location: to }); res.end(); };
  const raw = req.method === 'POST' ? await readBody(req) : null;
  const isMulti = String(req.headers['content-type'] || '').startsWith('multipart');
  const form = raw && !isMulti ? new URLSearchParams(raw.toString()) : null;
  calls.push({ method: req.method, path: u.pathname, form, multipart: raw && isMulti ? raw.toString('latin1') : null });

  if (u.pathname === '/login' && req.method === 'GET') {
    return send(page('<form action="/login" method="post"><input type="hidden" name="_csrf" value="TOK"><input name="username"><input type="password" name="password"></form>'));
  }
  if (u.pathname === '/login' && req.method === 'POST') {
    if (form.get('_csrf') === 'TOK' && form.get('username') === 'admin' && form.get('password') === 'ok') {
      res.writeHead(302, { location: '/', 'set-cookie': 'sid=1; Path=/' }); return res.end();
    }
    return redirect(form.get('password') === 'khoa' ? '/login?locked' : '/login?error');
  }
  if (!authed) return redirect('/login');
  if (u.pathname === '/') return send(page('<h1>Tổng quan</h1>'));
  if (u.pathname === '/imports/new') {
    return send(page(`<form action="${flags.foreignAction ? 'https://evil.example/x' : '/imports?_csrf=TOK'}" method="post" enctype="multipart/form-data"><select id="carrier" name="carrier"></select><input type="file" name="file"></form>
      <details><div class="panel stack"><h3>J&amp;T Express</h3><p><strong>Xuất từ ngày 06/11/2026 đến ngày 22/11/2026 (hôm nay)</strong>, lọc theo thời gian tạo đơn.</p></div>
      <div class="panel stack"><h3>Viettel Post</h3><p>Chưa nhập đơn nào của hãng này.</p></div></details>`));
  }
  if (u.pathname === '/imports' && req.method === 'POST') return redirect('/imports/7/mapping');
  if (u.pathname === '/imports/7/mapping') {
    return send(page(`<form action="/imports/7/preview" method="post" id="mapform"><input type="hidden" name="_csrf" value="TOK"><input type="hidden" name="headerRow" value="1">
      <div class="maprow"><label>Mã vận đơn <span class="badge info">Bắt buộc</span></label><select name="col_TRACKING"><option value="">(không có)</option><option value="Mã vận đơn" selected>Mã vận đơn</option></select></div>
      <div class="maprow"><label>SĐT <span class="badge info">Bắt buộc</span></label><select name="col_PHONE"><option value="">(không có)</option><option value="SĐT người nhận" ${flags.missingColumn ? '' : 'selected'}>SĐT người nhận</option></select></div>
      <div class="maprow"><label>Mã đơn</label><select name="col_ORDER_REF"><option value="" selected>(không có)</option></select></div></form>`));
  }
  if (u.pathname === '/imports/7/preview') {
    return send(page(`<div class="cards c5"><div class="card"><div class="big">120</div><div class="label">Tổng số dòng</div></div><div class="card"><div class="big">118</div><div class="label">Dòng hợp lệ</div></div><div class="card"><div class="big">2</div><div class="label">Dòng lỗi</div></div></div>
      <div class="notice"><strong>1 trạng thái chưa rõ nghĩa</strong></div>
      <form action="/imports/7/commit" method="post"><input type="hidden" name="_csrf" value="TOK"><input type="hidden" name="headerRow" value="${form.get('headerRow')}"><input type="hidden" name="col_TRACKING" value="${form.get('col_TRACKING')}"><button type="submit" class="btn">Xác nhận nhập</button></form>`));
  }
  if (u.pathname === '/imports/7/commit') return redirect('/imports/7');
  if (u.pathname === '/imports/7') return send(page('<div class="cards"><div class="card"><div class="big">118</div><div class="label">Đã nhập</div></div></div>'));
  if (u.pathname === '/imports/settlement' && req.method === 'GET') {
    return send(page(`${flags.settleDone ? '<div class="notice ok">Đã nhập xong 2 kỳ</div>' : ''}<p class="hint">Kỳ mới nhất đã nhập kết thúc ngày <strong>21/11/2026</strong>; hãy tải</p>
      <form action="/imports/settlement?_csrf=TOK" method="post" enctype="multipart/form-data"><input type="file" name="file"></form>
      <table><tr><th>Kỳ</th></tr><tr><td class="mono">024LC29229-20261120-1122</td></tr><tr><td class="mono">024LC29229-20261118-1119</td></tr></table>`));
  }
  if (u.pathname === '/imports/settlement' && req.method === 'POST') return redirect('/imports/settlement/3');
  if (u.pathname === '/imports/settlement/3') {
    return send(page(`<div class="cards c5"><div class="card"><div class="big">2</div><div class="label">Kỳ đối soát</div></div><div class="card"><div class="big">40</div><div class="label">Dòng hợp lệ</div></div></div>
      <div class="notice ok"><strong>1.234 đơn sẽ được đổi thành Giao thành công theo file đối soát</strong> J&amp;T đã ghi ký nhận</div>
      <form action="/imports/settlement/3/commit" method="post"><input type="hidden" name="_csrf" value="TOK"><button type="submit" class="btn">Xác nhận nhập</button></form>`));
  }
  if (u.pathname === '/imports/settlement/3/commit') { flags.settleDone = true; return redirect('/imports/settlement'); }
  send('không có', 404);
});

let base;
test.before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
test.after(() => server.close());

const file = [{ name: 'jt_06-11-2026_22-11-2026.xlsx', bytes: new Uint8Array([80, 75, 3, 4, 1, 2, 3]) }];

test('chưa đăng nhập thì isLoggedIn sai; sai mật khẩu và bị khóa báo đúng', async () => {
  jar = '';
  const c = new AdhClient(base);
  assert.equal(await c.isLoggedIn(), false);
  await assert.rejects(c.login('admin', 'sai'), /Sai tên đăng nhập hoặc mật khẩu/);
  await assert.rejects(c.login('admin', 'khoa'), /đợi 15 phút/);
});

test('đăng nhập đúng gửi kèm CSRF và giữ phiên', async () => {
  const c = new AdhClient(base);
  await c.login('admin', 'ok');
  const post = calls.filter((x) => x.path === '/login' && x.method === 'POST').at(-1);
  assert.equal(post.form.get('_csrf'), 'TOK');
  assert.equal(await c.isLoggedIn(), true);
});

test('đọc gợi ý ngày xuất của J&T (hãng khác bị bỏ qua)', async () => {
  const c = new AdhClient(base);
  const a = await c.jtAdvice();
  assert.equal(a.hasData, true);
  assert.equal(a.ranges.length, 1);
  assert.equal(fmtVnDate(a.ranges[0].from), '06/11/2026');
  assert.equal(fmtVnDate(a.ranges[0].to), '22/11/2026');
});

test('tải đơn lên, qua bước chọn cột, xem trước rồi mới xác nhận', async () => {
  const c = new AdhClient(base);
  const p = await c.uploadOrders(file);
  assert.equal(p.batchId, 7);
  assert.equal(p.cards.find((x) => /hợp lệ/.test(x.label)).value, 118);
  assert.equal(p.canCommit, true);
  assert.match(p.notices[0], /chưa rõ nghĩa/);
  const up = calls.filter((x) => x.path === '/imports' && x.method === 'POST').at(-1);
  assert.match(up.multipart, /name="carrier"\r\n\r\nJT_EXPRESS/);
  assert.match(up.multipart, /filename="jt_06-11-2026_22-11-2026.xlsx"/);
  const prev = calls.filter((x) => x.path === '/imports/7/preview').at(-1);
  assert.equal(prev.form.get('col_TRACKING'), 'Mã vận đơn');
  assert.equal(prev.form.get('_csrf'), 'TOK');
  assert.equal(calls.filter((x) => x.path === '/imports/7/commit').length, 0, 'chưa lưu gì trước khi xác nhận');
  const done = await c.commitOrders(p);
  assert.match(done.url, /\/imports\/7$/);
  assert.equal(done.cards[0].value, 118);
});

test('thiếu cột bắt buộc thì dừng, không xem trước', async () => {
  flags.missingColumn = true;
  const c = new AdhClient(base);
  await assert.rejects(c.uploadOrders(file), /chưa đoán được hết cột bắt buộc/);
  flags.missingColumn = false;
});

test('không gửi form tới máy chủ lạ', async () => {
  flags.foreignAction = true;
  const c = new AdhClient(base);
  await assert.rejects(c.uploadOrders(file), /địa chỉ lạ/);
  flags.foreignAction = false;
});

test('đối soát: đọc kỳ mới nhất, tải lên, xem trước, xác nhận', async () => {
  const c = new AdhClient(base);
  const advice = await c.settlementAdvice();
  assert.equal(advice.latestEnd, '21/11/2026');
  assert.deepEqual(advice.codes, ['024LC29229-20261120-1122', '024LC29229-20261118-1119']);
  const p = await c.uploadSettlement([{ name: 'KH1-20261021-1022.xlsx', bytes: new Uint8Array([1, 2, 3]) }]);
  assert.equal(p.cards.find((x) => /hợp lệ/.test(x.label)).value, 40);
  assert.equal(p.upgraded, 1234, 'đọc số đơn sẽ được nâng lên Giao thành công');
  assert.equal(calls.filter((x) => x.path === '/imports/settlement/3/commit').length, 0);
  assert.match(await c.commitSettlement(p), /Đã nhập xong 2 kỳ/);
});

test('nhận ra adh đoán nhầm cột Mã vận đơn là cột trạng thái', () => {
  const row = (label, sel) => `<div class="maprow"><label>${label}</label><select><option value="">(không có)</option><option value="${sel}" selected>${sel}</option></select></div>`;
  const doc = (tracking, status) => new DOMParser().parseFromString(`<html><body>${row('Mã vận đơn <span class="badge">Bắt buộc</span>', tracking)}${row('Trạng thái đơn <span class="badge">Bắt buộc</span>', status)}</body></html>`, 'text/html');
  assert.equal(wrongTrackingColumn(doc('Trạng thái vận đơn', 'Trạng thái vận đơn')), 'Trạng thái vận đơn');
  assert.equal(wrongTrackingColumn(doc('Mã vận đơn', 'Trạng thái vận đơn')), '');
});
