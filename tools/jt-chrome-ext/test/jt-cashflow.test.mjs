// Các hàm chạy trong trang "Dòng tiền" của J&T, thử trên DOM dựng theo trang J&T thật (ngày 18/12/2026).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseHTML } from 'linkedom';
import { jtCashState, jtPeriodDownload, jtPeriodNextPage, jtInstall } from '../lib/jt-page.js';

const row = (code, id = 'icon-download') => `<tr><td><div class="reconciliationNumber"><p class="cycle-btn">${code}</p><span>Đã đối soát</span></div></td>
  <td>1,000 đ</td><td><button class="el-button el-button--text"><svg><use xlink:href="#${id}"></use></svg></button></td></tr>`;

function load(html, pathname = '/cashFlow') {
  const { document, window } = parseHTML(`<html><body>${html}</body></html>`);
  // linkedom không có bố cục: coi mọi phần tử là đang hiện.
  Object.defineProperty(document.defaultView.HTMLElement.prototype, 'offsetParent', { get() { return document.body; }, configurable: true });
  globalThis.document = document;
  globalThis.location = { href: `https://khachhang.jtexpress.vn${pathname}`, pathname };
  return window;
}

const table = (...rows) => `<input placeholder="Chu kỳ đối soát" value="19-11-2026 --- 18-12-2026">
  <div class="el-table__body"><table><tbody>${rows.join('')}</tbody></table></div>`;

test('đọc các kỳ đang hiện trên trang Dòng tiền', () => {
  load(table(row('024LC29229-20261216-1217'), row('024LC29229-20261214-1215'), row('024LC29229-20261216-1217')));
  const s = jtCashState();
  assert.equal(s.hasTable, true);
  assert.equal(s.loginPage, false);
  assert.equal(s.loading, false);
  assert.equal(s.hasNext, false);
  assert.equal(s.range, '19-11-2026 --- 18-12-2026');
  assert.deepEqual(s.codes, ['024LC29229-20261216-1217', '024LC29229-20261214-1215']);
});

test('trang đăng nhập và đang tải được nhận ra', () => {
  load('<div class="el-loading-mask"></div>', '/login');
  const s = jtCashState();
  assert.equal(s.loginPage, true);
  assert.equal(s.hasTable, false);
  assert.equal(s.loading, true);
});

test('Trang sau chỉ bấm khi nút còn bật', () => {
  const w = load(`${table(row('024LC29229-20261216-1217'))}<div class="el-pagination"><button class="btn-next"></button></div>`);
  let clicks = 0;
  w.document.querySelector('.btn-next').addEventListener('click', () => clicks++);
  assert.equal(jtCashState().hasNext, true);
  assert.equal(jtPeriodNextPage(), true);
  assert.equal(clicks, 1);
  load(`${table()}<div class="el-pagination"><button class="btn-next" disabled></button></div>`);
  assert.equal(jtCashState().hasNext, false);
  assert.equal(jtPeriodNextPage(), false);
});

test('Tải về bấm đúng nút của đúng kỳ, kỳ không có thì báo false', () => {
  const w = load(table(row('024LC29229-20261216-1217'), row('024LC29229-20261214-1215')));
  const clicked = [];
  w.document.querySelectorAll('button').forEach((b, i) => b.addEventListener('click', () => clicked.push(i)));
  assert.equal(jtPeriodDownload('024LC29229-20261214-1215'), true);
  assert.deepEqual(clicked, [1]);
  assert.equal(jtPeriodDownload('024LC29229-20250101-0102'), false);
  assert.deepEqual(clicked, [1]);
});

test('bộ bắt file: noSave giữ file lại và không cho trình duyệt tải xuống; tắt noSave thì tải như cũ', async () => {
  const created = [];
  class FakeAnchor { constructor(href, download) { this.href = href; this.download = download; } }
  const origClicks = [];
  FakeAnchor.prototype.click = function () { origClicks.push(this.download); };
  const win = {};
  globalThis.window = win;
  globalThis.HTMLAnchorElement = FakeAnchor;
  globalThis.EventTarget = class { dispatchEvent() { return true; } };
  globalThis.URL = Object.assign(function URLShim() {}, { createObjectURL: (b) => { const u = `blob:x/${created.length}`; created.push(u); return u; } });
  globalThis.Blob = class Blob {};
  jtInstall(true);
  const blob = new Blob();
  const u = URL.createObjectURL(blob);
  new FakeAnchor(u, 'a.xlsx').click();
  assert.deepEqual(origClicks, [], 'noSave: không gọi click gốc nên file không xuống đĩa');
  assert.equal(win.__adhCap.items.length, 1);
  assert.equal(win.__adhCap.items[0].name, 'a.xlsx');
  jtInstall(false); // gọi lại để đổi chế độ
  const u2 = URL.createObjectURL(new Blob());
  new FakeAnchor(u2, 'b.xlsx').click();
  assert.deepEqual(origClicks, ['b.xlsx'], 'tắt noSave: trình duyệt tải xuống như cũ');
  assert.equal(win.__adhCap.items.length, 2, 'vẫn bắt được file');
});
