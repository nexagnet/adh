// Trung tâm tải xuống của J&T (từ 02/01/2027). DOM dựng theo trang J&T thật quan sát ngày 02/01/2027.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseHTML } from 'linkedom';
import {
  jtInstall, jtArmLinks, jtDrain, jtDismissExportBox, jtDownloadCenterState, jtDownloadCenterDownload, jtOpenDownloadCenter, jtCloseDownloadCenter,
} from '../lib/jt-page.js';
import { pickNewExportRow, tabLeftMessage, vnStamp } from '../lib/util.js';

const TAG = { done: '<span class="download-center__status el-tag el-tag--success">Đã hoàn thành</span>',
  failed: '<span class="download-center__status el-tag el-tag--danger">Thất bại</span>',
  pending: '<span class="download-center__status el-tag"><i class="el-icon-loading download-center__status-icon"></i>Đang xử lý</span>' };

/** Bảng có hai bản như trang thật: bản chính (chữ, nút ẩn) và bản cố định bên phải (nút). */
function drawer(rows, open = true) {
  const main = rows.map((r) => `<tr class="ccmvn-table__row"><td><div class="cell">${r.time}</div></td><td><div class="cell">${r.name}</div></td><td>${TAG[r.status]}</td><td></td></tr>`).join('');
  const fixed = rows.map((r) => `<tr class="ccmvn-table__row"><td><div class="cell">${r.time}</div></td><td><div class="cell">${r.name}</div></td><td>${TAG[r.status]}</td><td>${r.status === 'done' ? `<button class="ccmvn-button ccmvn-button--text" data-dl="${r.time}"><span>Tải về</span></button>` : ''}<button class="ccmvn-button download-center__delete" data-del="${r.time}"><span>Xóa</span></button></td></tr>`).join('');
  return `<div class="el-drawer rtl download-center-drawer" ${open ? '' : 'data-closed="1"'}><button class="el-drawer__close-btn">x</button>
    <div class="download-center__body"><div class="download-center__toolbar"><button class="ccmvn-button--primary">Làm mới</button></div>
    <div class="ccmvn-table download-center__table"><div class="ccmvn-table__body-wrapper"><table><tbody>${main}</tbody></table></div>
    <div class="ccmvn-table__fixed-right"><table><tbody>${fixed}</tbody></table></div></div></div></div>`;
}

function load(html) {
  const { document, window } = parseHTML(`<html><body>${html}</body></html>`);
  // linkedom không có bố cục: phần tử đang hiện, trừ ngăn có data-closed.
  Object.defineProperty(document.defaultView.HTMLElement.prototype, 'offsetParent', {
    get() { return this.closest?.('[data-closed]') ? null : document.body; }, configurable: true,
  });
  globalThis.document = document;
  return { document, window };
}

const ROWS = [
  { time: '2027-01-02 20:27:13', name: 'Xuất đơn hàng VIP', status: 'done' },
  { time: '2027-01-02 19:00:00', name: 'Xuất đối soát', status: 'done' },
];

test('đọc các dòng của Trung tâm tải xuống, gộp hai bản bảng theo giờ', () => {
  load(drawer(ROWS));
  const st = jtDownloadCenterState();
  assert.equal(st.open, true);
  assert.equal(st.rows.length, 2);
  const r = st.rows.find((x) => x.time === '2027-01-02 20:27:13');
  assert.equal(r.name, 'Xuất đơn hàng VIP');
  assert.equal(r.status, 'done');
  assert.equal(r.canDownload, true);
});

test('nhận ra dòng đang xử lý và dòng lỗi', () => {
  load(drawer([{ time: '2027-01-02 21:00:00', name: 'Xuất đơn hàng VIP', status: 'pending' }, { time: '2027-01-02 20:00:00', name: 'Xuất đơn hàng VIP', status: 'failed' }]));
  const st = jtDownloadCenterState();
  assert.equal(st.rows.find((x) => x.time.endsWith('21:00:00')).status, 'pending');
  assert.equal(st.rows.find((x) => x.time.endsWith('21:00:00')).canDownload, false);
  assert.equal(st.rows.find((x) => x.time.endsWith('20:00:00')).status, 'failed');
});

test('ngăn đóng thì báo chưa mở, không đọc dòng', () => {
  load(drawer(ROWS, false));
  assert.deepEqual(jtDownloadCenterState(), { open: false, loading: false, rows: [] });
});

test('"Tải về" bấm đúng dòng theo giờ, không bao giờ bấm Xóa', () => {
  const { document } = load(drawer(ROWS));
  const clicked = [];
  for (const b of document.querySelectorAll('button')) b.click = () => clicked.push(b.getAttribute('data-dl') ? `dl:${b.getAttribute('data-dl')}` : `btn:${b.textContent.trim()}`);
  assert.equal(jtDownloadCenterDownload('2027-01-02 20:27:13'), true);
  assert.deepEqual(clicked, ['dl:2027-01-02 20:27:13']);
  assert.equal(jtDownloadCenterDownload('2030-01-01 00:00:00'), false);
});

test('đóng ngăn bằng nút đóng của ngăn', () => {
  const { document } = load(drawer(ROWS));
  let closed = 0;
  document.querySelector('.el-drawer__close-btn').click = () => { closed++; };
  assert.equal(jtCloseDownloadCenter(), true);
  assert.equal(closed, 1);
});

test('mở ngăn: đã mở thì không bấm lại; chưa có nút thì báo rõ', async () => {
  load(drawer(ROWS));
  assert.deepEqual(await jtOpenDownloadCenter(), { ok: true });
  load('<button>Tra cứu</button>');
  const r = await jtOpenDownloadCenter();
  assert.equal(r.ok, false);
  assert.match(r.reason, /Trung tâm tải xuống/);
});

const box = (msg, ...btns) => `<div class="el-message-box"><div class="el-message-box__message"><p>${msg}</p></div><div class="el-message-box__btns">${btns.join('')}</div></div>`;

test('hộp báo thành công: bấm nút chính để mở Trung tâm tải xuống', () => {
  const { document } = load(box('Xuất thành công, có mở Trung tâm tải xuống không?', '<button class="el-button">Đóng</button>', '<button class="el-button el-button--primary">Mở</button>'));
  const clicked = [];
  for (const b of document.querySelectorAll('button')) b.click = () => clicked.push(b.textContent);
  const r = jtDismissExportBox();
  assert.equal(r.box, true);
  assert.deepEqual(clicked, ['Mở']);
});

test('hộp lạ (không nói về tải xuống) thì chỉ đóng, không bấm nút chính', () => {
  const { document } = load(box('Bạn chắc chắn xóa?', '<button class="el-button">Hủy</button>', '<button class="el-button el-button--primary">Xác nhận</button>'));
  const clicked = [];
  for (const b of document.querySelectorAll('button')) b.click = () => clicked.push(b.textContent);
  jtDismissExportBox();
  assert.deepEqual(clicked, ['Hủy']);
});

test('không có hộp thì không làm gì', () => {
  load('<div>trang</div>');
  assert.deepEqual(jtDismissExportBox(), { box: false });
});

// ---- bắt link file ----

function page() {
  const { window } = load('<div></div>');
  globalThis.window = { __adhCap: undefined };
  globalThis.URL.createObjectURL = () => 'blob:x';
  globalThis.HTMLAnchorElement = window.HTMLAnchorElement;
  globalThis.EventTarget = window.EventTarget;
  return window;
}

test('link file chỉ được ghi khi đã bật jtArmLinks, và noSave chặn việc mở thẻ', () => {
  const w = page();
  jtInstall(true);
  const a = w.document.createElement('a');
  a.href = 'https://pro-jmsvn-file.jtexpress.vn/x/Data.xlsx?Signature=s'; a.target = '_blank';
  a.click();
  assert.equal(globalThis.window.__adhCap.links.length, 0, 'chưa bật thì không ghi');
  assert.equal(jtArmLinks(true), true);
  a.click();
  assert.equal(globalThis.window.__adhCap.links.length, 1);
  jtArmLinks(false);
});

test('tên miền không phải jtexpress.vn thì không tải, chỉ báo tên miền', async () => {
  page();
  globalThis.window.__adhCap = { v: 2, items: [], links: [{ href: 'https://evil.example.com/a.xlsx?Signature=s', name: '', taken: false }] };
  let fetched = 0;
  globalThis.fetch = async () => { fetched++; return {}; };
  const out = await jtDrain();
  assert.deepEqual(out, [{ blockedHost: 'evil.example.com' }]);
  assert.equal(fetched, 0);
});

test('tải link jtexpress.vn bằng credentials omit và chỉ nhận file .xlsx (PK)', async () => {
  page();
  globalThis.FileReader = class { readAsDataURL(b) { b.arrayBuffer().then((ab) => { this.result = `data:;base64,${Buffer.from(ab).toString('base64')}`; this.onload(); }); } };
  const calls = [];
  globalThis.fetch = async (u, o) => { calls.push(o.credentials); return { ok: true, blob: async () => new Blob([new Uint8Array([0x50, 0x4b, 3, 4])]) }; };
  globalThis.window.__adhCap = { v: 2, items: [], links: [{ href: 'https://pro-jmsvn-file.jtexpress.vn/x/Data.xlsx?Signature=s', name: '', taken: false }] };
  const out = await jtDrain();
  assert.deepEqual(calls, ['omit']);
  assert.equal(out.length, 1);
  assert.equal(Buffer.from(out[0].b64, 'base64').length, 4);
  // không phải xlsx
  globalThis.fetch = async () => ({ ok: true, blob: async () => new Blob([new Uint8Array([0x3c, 0x68, 0x74])]) });
  globalThis.window.__adhCap.links.push({ href: 'https://pro-jmsvn-file.jtexpress.vn/y.xlsx', name: '', taken: false });
  const out2 = await jtDrain();
  assert.match(out2[0].error, /không phải file Excel/);
  // lỗi mạng: thông báo không chứa link
  globalThis.fetch = async () => { throw new TypeError('Failed to fetch https://secret'); };
  globalThis.window.__adhCap.links.push({ href: 'https://pro-jmsvn-file.jtexpress.vn/z.xlsx?Signature=s', name: '', taken: false });
  const out3 = await jtDrain();
  assert.match(out3[0].error, /TypeError/);
  assert.doesNotMatch(out3[0].error, /secret|Signature/);
});

// ---- hàm thuần ----

test('chọn dòng xuất đơn MỚI: giờ chưa có trước khi bấm, đúng loại, không quá cũ, mới nhất', () => {
  const rows = [
    { time: '2027-01-02 20:27:13', name: 'Xuất đơn hàng VIP', status: 'done' },
    { time: '2027-01-02 21:10:00', name: 'Xuất đối soát', status: 'done' },
    { time: '2027-01-02 21:05:00', name: 'Xuất đơn hàng VIP', status: 'pending' },
    { time: '2027-01-02 21:06:00', name: 'Xuất đơn hàng VIP', status: 'done' },
  ];
  const before = new Set(['2027-01-02 20:27:13']);
  assert.equal(pickNewExportRow(rows, before, '2027-01-02 21:00:00').time, '2027-01-02 21:06:00');
  assert.equal(pickNewExportRow(rows, before, '2027-01-02 21:30:00'), null);
  assert.equal(pickNewExportRow([rows[0]], before, ''), null);
  assert.equal(pickNewExportRow([], before, ''), null);
});

test('vnStamp ra giờ Việt Nam cùng dạng với cột Ngày đề xuất', () => {
  assert.equal(vnStamp(new Date('2027-01-02T13:27:13Z')), '2027-01-02 20:27:13');
  assert.equal(vnStamp(new Date('2027-01-02T13:27:13Z'), 3 * 60 * 1000), '2027-01-02 20:24:13');
});

test('câu báo tab đã đi nơi khác chỉ nêu tên miền, không nêu đường dẫn', () => {
  const m = tabLeftMessage('https://dash.infinityfree.com/login?token=abc');
  assert.match(m, /dash\.infinityfree\.com/);
  assert.doesNotMatch(m, /login|token|abc/);
  assert.match(tabLeftMessage('not a url'), /một trang khác/);
});

test('panel.js: bộ bắt link bật trước khi bấm Tải về và chỉ tắt sau vòng chờ file (trang J&T tạo thẻ a sau khi xin link)', async () => {
  const { readFileSync } = await import('node:fs');
  const src = readFileSync(new URL('../panel.js', import.meta.url), 'utf8').replace(/\r\n/g, '\n');
  const body = src.slice(src.indexOf('async function exportOne'), src.indexOf('async function exportRange'));
  const arm = body.indexOf('jt.jtArmLinks, [true]');
  const click = body.indexOf('jt.jtDownloadCenterDownload');
  const drain = body.lastIndexOf('jt.jtDrain');
  const disarm = body.indexOf('jt.jtArmLinks, [false]');
  assert.ok(arm > 0 && arm < click, 'bật bắt link trước khi bấm');
  assert.ok(disarm > drain, 'chỉ tắt bắt link sau vòng chờ file');
  assert.doesNotMatch(body, /jtInstall, \[false\]/, 'không để file rơi xuống thư mục Tải xuống / mở thẻ xem file');
});
