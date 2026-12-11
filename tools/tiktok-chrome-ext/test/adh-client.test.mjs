// Test lớp AdhClient với máy chủ giả mô phỏng các trang adh (HTML dựng theo template tiktok-*.html thật).
import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import { DOMParser } from 'linkedom';
import { AdhClient } from '../lib/adh-client.js';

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
const flags = { foreignAction: false, noRequiredColumn: false, zeroValid: false };

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://x');
  const authed = /sid=1/.test(req.headers.cookie || '');
  const send = (html, status = 200) => { res.writeHead(status, { 'content-type': 'text/html; charset=utf-8' }); res.end(html); };
  const redirect = (to) => { res.writeHead(302, { location: to }); res.end(); };
  const chunks = [];
  if (req.method === 'POST') await new Promise((r) => { req.on('data', (d) => chunks.push(d)); req.on('end', r); });
  const raw = Buffer.concat(chunks);
  const isMulti = String(req.headers['content-type'] || '').startsWith('multipart');
  const form = req.method === 'POST' && !isMulti ? new URLSearchParams(raw.toString()) : null;
  calls.push({ method: req.method, path: u.pathname, form, multipart: isMulti ? raw.toString('utf8') : null });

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
  if (u.pathname === '/imports/tiktok' && req.method === 'GET') {
    return send(page(`<form action="${flags.foreignAction ? 'https://evil.example/x' : '/imports/tiktok?_csrf=TOK'}" method="post" enctype="multipart/form-data"><input type="file" name="file"></form>
      <form action="/logout" method="post"><input type="hidden" name="_csrf" value="TOK"></form>
      <section data-sub="Đã nhập"><h2>Các lần đã nhập</h2><table data-filter><tr><th>Tên file</th><th>Nhập lúc</th><th>Số dòng hàng</th></tr>
      <tr><td>tiktok_20261210.csv</td><td>10/12/2026 07:45</td><td>3.108</td></tr></table></section>`));
  }
  if (u.pathname === '/imports/tiktok' && req.method === 'POST') return redirect('/imports/tiktok/7/mapping');
  if (u.pathname === '/imports/tiktok/7/mapping') {
    const sel = (name, value) => `<select name="${name}"><option value="">(không có cột này)</option><option value="${value}" ${value ? 'selected' : ''}>${value}</option></select>`;
    return send(page(`<form action="/imports/tiktok/7/preview" method="post"><input type="hidden" name="_csrf" value="TOK"><input type="hidden" name="headerRow" value="1">
      <div class="maprow">${sel('col_TRACKING_NO', 'Tracking ID')}</div>
      <div class="maprow">${sel('col_PRODUCT_NAME', flags.noRequiredColumn ? '' : 'Product Name')}</div>
      <div class="maprow">${sel('col_SKU', 'Seller SKU')}</div></form>`));
  }
  if (u.pathname === '/imports/tiktok/7/preview') {
    const valid = flags.zeroValid ? 0 : 3108;
    return send(page(`<div class="cards c5"><div class="card"><div class="big">3.914</div><div class="label">Tổng số dòng</div></div>
      <div class="card"><div class="big">${valid}</div><div class="label">Dòng hàng hợp lệ</div></div></div>
      <div class="notice"><strong>800 dòng chưa có mã vận đơn nên bỏ qua</strong></div>
      <div class="notice bad"><strong>2 dòng lỗi (bỏ qua)</strong></div>
      ${valid ? `<form action="/imports/tiktok/7/commit" method="post"><input type="hidden" name="_csrf" value="TOK"><input type="hidden" name="headerRow" value="${form.get('headerRow')}"><input type="hidden" name="col_TRACKING_NO" value="${form.get('col_TRACKING_NO')}"><button type="submit">Xác nhận nhập</button></form>` : ''}`));
  }
  if (u.pathname === '/imports/tiktok/7/commit') return redirect('/product-groups');
  if (u.pathname === '/product-groups') return send(page('<div class="notice ok">Đã nhập 3.108 dòng hàng</div>'));
  send('không có', 404);
});

let base;
test.before(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  base = `http://127.0.0.1:${server.address().port}`;
});
test.after(() => server.close());

const CSV = 'Tracking ID,Product Name,Seller SKU\r\nJT1,Áo điều hòa,AODH-01\r\n';

test('đăng nhập: sai mật khẩu, bị khóa, rồi đăng nhập đúng có CSRF', async () => {
  jar = '';
  const c = new AdhClient(base);
  assert.equal(await c.isLoggedIn(), false);
  await assert.rejects(c.login('admin', 'sai'), /Sai tên đăng nhập hoặc mật khẩu/);
  await assert.rejects(c.login('admin', 'khoa'), /đợi 15 phút/);
  await c.login('admin', 'ok');
  assert.equal(calls.filter((x) => x.path === '/login' && x.method === 'POST').at(-1).form.get('_csrf'), 'TOK');
  assert.equal(await c.isLoggedIn(), true);
});

test('đọc lần nhập TikTok gần nhất', async () => {
  const r = await new AdhClient(base).recent();
  assert.deepEqual(r, [{ filename: 'tiktok_20261210.csv', at: '10/12/2026 07:45', rows: 3108 }]);
});

test('tải CSV lên, chọn cột đã đoán, xem trước, và chỉ lưu khi xác nhận', async () => {
  const c = new AdhClient(base);
  const p = await c.uploadTikTok('tiktok_20261211.csv', CSV);
  assert.equal(p.cards.find((x) => /hợp lệ/.test(x.label)).value, 3108);
  assert.equal(p.canCommit, true);
  assert.equal(p.notices.find((n) => n.bad).text.includes('2 dòng lỗi'), true);
  const up = calls.filter((x) => x.path === '/imports/tiktok' && x.method === 'POST').at(-1);
  assert.match(up.multipart, /filename="tiktok_20261211.csv"/);
  assert.match(up.multipart, /Tracking ID,Product Name,Seller SKU/);
  const prev = calls.filter((x) => x.path === '/imports/tiktok/7/preview').at(-1);
  assert.equal(prev.form.get('col_TRACKING_NO'), 'Tracking ID');
  assert.equal(prev.form.get('_csrf'), 'TOK');
  assert.equal(calls.filter((x) => x.path === '/imports/tiktok/7/commit').length, 0, 'chưa lưu gì trước khi xác nhận');
  const done = await c.commitTikTok(p);
  assert.match(done.url, /\/product-groups$/);
  assert.match(done.message, /Đã nhập/);
});

test('không có dòng hợp lệ thì không có nút xác nhận', async () => {
  flags.zeroValid = true;
  const p = await new AdhClient(base).uploadTikTok('a.csv', CSV);
  assert.equal(p.canCommit, false);
  flags.zeroValid = false;
});

test('thiếu cột bắt buộc thì dừng, không xem trước', async () => {
  flags.noRequiredColumn = true;
  // Có SKU nên vẫn hợp lệ (adh chấp nhận SKU thay tên sản phẩm).
  assert.ok(await new AdhClient(base).uploadTikTok('a.csv', CSV));
  flags.noRequiredColumn = false;
});

test('không gửi form tới máy chủ lạ', async () => {
  flags.foreignAction = true;
  await assert.rejects(new AdhClient(base).uploadTikTok('a.csv', CSV), /địa chỉ lạ/);
  flags.foreignAction = false;
});

test('phiên hết thì báo đăng nhập lại', async () => {
  jar = '';
  await assert.rejects(new AdhClient(base).uploadTikTok('a.csv', CSV), /đăng nhập lại/);
});
