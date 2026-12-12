import test from 'node:test';
import assert from 'node:assert/strict';
import {
  foldKey, guessColumns, findHeaderRow, stripToNeeded, parseCsv, toCsv, autoCommitVerdict, nextRunAt, isZip, NeedsHuman,
} from '../lib/util.js';

// Dữ liệu GIẢ hoàn toàn: tên, số điện thoại, địa chỉ bịa.
const HEADER = ['Order ID', 'Buyer Username', 'Recipient', 'Phone #', 'Detail Address', 'Tracking ID', 'Product Name', 'Seller SKU', 'Variation'];
const ROW1 = ['100001', 'nguoi_mua_gia_1', 'Nguyễn Văn Giả', '0900000001', '1 Đường Giả, Phường Giả', 'JT0000000001', 'Áo điều hòa quạt gió', 'AODH-01', 'Đen, L'];
const ROW2 = ['100002', 'nguoi_mua_gia_2', 'Trần Thị Giả', '0900000002', '2 Đường Giả', 'VP0000000002', 'Pin sạc 20000mAh', 'PIN-20K', 'Trắng'];

test('bỏ dấu và chuẩn hóa tiêu đề giống adh', () => {
  assert.equal(foldKey('  Mã   Vận Đơn '), 'ma van don');
  assert.equal(foldKey('Tên sản phẩm'), 'ten san pham');
});

test('đoán cột: ưu tiên khớp chính xác, không bao giờ chọn cột người mua', () => {
  const g = guessColumns(HEADER);
  assert.deepEqual(g, { TRACKING_NO: 5, PRODUCT_NAME: 6, SKU: 7, VARIATION: 8 });
  // "Recipient Phone SKU..." chứa chữ khóa nhưng là cột người nhận: bị loại ở bước "chứa từ khóa".
  const odd = guessColumns(['Recipient Tracking Note', 'Tracking ID', 'Product Name']);
  assert.equal(odd.TRACKING_NO, 1);
});

test('chỉ giữ bốn cột cần; tên, số điện thoại, địa chỉ người mua không còn trong kết quả', () => {
  const s = stripToNeeded([HEADER, ROW1, ROW2]);
  assert.deepEqual(s.columns, ['Tracking ID', 'Product Name', 'Seller SKU', 'Variation']);
  assert.equal(s.rows.length, 3);
  const csv = toCsv(s.rows);
  for (const secret of ['nguoi_mua_gia', 'Nguyễn Văn Giả', 'Trần Thị Giả', '0900000001', '0900000002', 'Đường Giả', '100001']) {
    assert.ok(!csv.includes(secret), `không được còn "${secret}"`);
  }
  assert.match(csv, /JT0000000001,Áo điều hòa quạt gió,AODH-01,"Đen, L"/);
});

test('tiêu đề không ở dòng 1, dòng trống và dòng chú thích bị bỏ', () => {
  const rows = [
    ['Báo cáo đơn hàng'],
    [],
    HEADER,
    ['Mã đơn', 'Tên', 'Người nhận', 'Điện thoại', 'Địa chỉ', 'Mã vận đơn của hãng vận chuyển', 'Tên sản phẩm', 'SKU', 'Phân loại'],
    ROW1,
    ['', '', '', '', '', '', '', '', ''],
    ROW2,
  ];
  assert.equal(findHeaderRow(rows), 2);
  const s = stripToNeeded(rows);
  assert.equal(s.rows.length, 3);
  assert.equal(s.dropped, 1);
});

test('file thiếu cột mã vận đơn thì dừng, không đưa gì ra', () => {
  assert.throws(() => stripToNeeded([['Order ID', 'Buyer Username', 'Product Name'], ['1', 'a', 'b']]), NeedsHuman);
});

test('chỉ có SKU, không có tên sản phẩm vẫn dùng được', () => {
  const s = stripToNeeded([['Tracking ID', 'Seller SKU', 'Phone'], ['JT1', 'AODH-01', '0900000001']]);
  assert.deepEqual(s.columns, ['Tracking ID', 'Seller SKU']);
});

test('đọc CSV: BOM, ngoặc kép, xuống dòng trong ô, dấu chấm phẩy', () => {
  const rows = parseCsv('﻿a;b;c\r\n"x;1";"dòng\nhai";"q ""y"""\r\n');
  assert.deepEqual(rows, [['a', 'b', 'c'], ['x;1', 'dòng\nhai', 'q "y"']]);
  assert.deepEqual(parseCsv(toCsv([['a,b', 'c"d', 'e']])), [['a,b', 'c"d', 'e']]);
});

test('nhận ra file zip (xlsx)', () => {
  assert.equal(isZip(new Uint8Array([0x50, 0x4b, 3, 4, 0])), true);
  assert.equal(isZip(new TextEncoder().encode('Tracking ID,Product')), false);
});

const card = (label, value) => ({ label, value });
const clean = () => ({
  canCommit: true,
  cards: [card('Tổng số dòng', 40), card('Dòng hàng hợp lệ', 40), card('Vận đơn chưa có đơn trong Adh', 12)],
  notices: [{ text: '12 vận đơn chưa có đơn tương ứng trong Adh', bad: false }],
});

test('chỉ tự xác nhận khi bản xem trước sạch; vận đơn chưa có đơn là bình thường', () => {
  assert.equal(autoCommitVerdict(clean()).ok, true);
  assert.equal(autoCommitVerdict({ ...clean(), canCommit: false }).ok, false);
  assert.equal(autoCommitVerdict({ ...clean(), cards: [card('Dòng hàng hợp lệ', 0)] }).ok, false);
  const err = { ...clean(), notices: [{ text: '2 dòng lỗi (bỏ qua) Dòng 5: ...', bad: true }] };
  assert.match(autoCommitVerdict(err).reason, /2 dòng lỗi/);
});

test('giờ chạy kế tiếp của lịch hằng ngày', () => {
  const now = new Date(2026, 11, 11, 9, 0, 0).getTime();
  assert.equal(new Date(nextRunAt('07:45', now)).getDate(), 12);
  assert.equal(new Date(nextRunAt('18:15', now)).getDate(), 11);
  assert.throws(() => nextRunAt('25:00', now));
});

test('Chrome báo "Tabs cannot be edited right now": chờ rồi thử lại, lỗi khác thì ném ngay', async () => {
  const { retryTabsBusy, isTabsBusy } = await import('../lib/util.js');
  assert.equal(isTabsBusy(new Error('Tabs cannot be edited right now (user may be dragging a tab).')), true);
  let n = 0;
  const r = await retryTabsBusy(async () => { if (++n < 3) throw new Error('Tabs cannot be edited right now (user may be dragging a tab).'); return 'ok'; }, { wait: 1 });
  assert.equal(r, 'ok'); assert.equal(n, 3);
  let m = 0;
  await assert.rejects(retryTabsBusy(async () => { m++; throw new Error('No tab with id 5'); }, { wait: 1 }), /No tab/);
  assert.equal(m, 1);
  await assert.rejects(retryTabsBusy(async () => { throw new Error('Tabs cannot be edited right now'); }, { tries: 2, wait: 1 }), /Tabs cannot/);
});
