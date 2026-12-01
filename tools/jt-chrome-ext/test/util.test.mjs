import test from 'node:test';
import assert from 'node:assert/strict';
import {
  parseVnDate, fmtVnDate, splitRange, halveRange, datesIn, parseShownCount, parseExportCount,
  parseSettlementLatestEnd, SETTLEMENT_FILE, bytesToBase64, base64ToBytes, basename, toIsoDay, fromIsoDay,
} from '../lib/util.js';

test('ngày dd/MM/yyyy đi và về', () => {
  assert.equal(fmtVnDate(parseVnDate('06/11/2026')), '06/11/2026');
  assert.throws(() => parseVnDate('2026-11-06'));
  assert.equal(toIsoDay(fromIsoDay('2026-11-06')), '2026-11-06');
});

test('chia khoảng dài thành các đoạn tối đa 31 ngày, không sót ngày', () => {
  const parts = splitRange(parseVnDate('01/01/2026'), parseVnDate('15/03/2026'));
  assert.deepEqual(parts.map((p) => `${fmtVnDate(p.from)}-${fmtVnDate(p.to)}`),
    ['01/01/2026-31/01/2026', '01/02/2026-03/03/2026', '04/03/2026-15/03/2026']);
  const one = splitRange(parseVnDate('06/11/2026'), parseVnDate('22/11/2026'));
  assert.equal(one.length, 1);
  assert.throws(() => splitRange(parseVnDate('22/11/2026'), parseVnDate('06/11/2026')));
});

test('chia đôi khoảng ngày khi vượt 500 đơn', () => {
  const [a, b] = halveRange(parseVnDate('01/11/2026'), parseVnDate('10/11/2026'));
  assert.equal(fmtVnDate(a.to), '05/11/2026');
  assert.equal(fmtVnDate(b.from), '06/11/2026');
  const two = halveRange(parseVnDate('01/11/2026'), parseVnDate('02/11/2026'));
  assert.equal(fmtVnDate(two[0].to), '01/11/2026');
  assert.equal(fmtVnDate(two[1].from), '02/11/2026');
  assert.equal(halveRange(parseVnDate('01/11/2026'), parseVnDate('01/11/2026')), null);
});

test('đọc số đơn và nhãn nút Xuất', () => {
  assert.equal(parseShownCount('Hiển thị: 1.234 đơn hàng'), 1234);
  assert.equal(parseShownCount('chưa có'), null);
  assert.equal(parseExportCount('Xuất (37)'), 37);
  assert.equal(parseExportCount('Xuất'), null);
});

test('đọc ngày trong đoạn chữ và kỳ đối soát mới nhất', () => {
  assert.equal(datesIn('Xuất từ ngày 06/11/2026 đến ngày 22/11/2026').length, 2);
  assert.equal(parseSettlementLatestEnd('... Kỳ mới nhất đã nhập kết thúc ngày 21/11/2026; hãy'), '21/11/2026');
  assert.equal(parseSettlementLatestEnd('Chưa nhập kỳ đối soát nào'), null);
});

test('tên file đối soát', () => {
  assert.ok(SETTLEMENT_FILE.test('KH12345-20261021-1022.xlsx'));
  assert.ok(!SETTLEMENT_FILE.test('Data 22-11-2026 ĐƠN HÀNG.xlsx'));
  assert.equal(basename('C:\\Users\\a\\Downloads\\KH1-20261021-1022.xlsx'), 'KH1-20261021-1022.xlsx');
});

test('base64 đi và về với dữ liệu lớn', () => {
  const bytes = Uint8Array.from({ length: 100000 }, (_, i) => i % 256);
  assert.deepEqual(base64ToBytes(bytesToBase64(bytes)), bytes);
});
