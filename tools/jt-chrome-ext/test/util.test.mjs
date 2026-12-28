import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  parseVnDate, fmtVnDate, splitRange, halveRange, datesIn, parseShownCount, parseExportCount,
  parseSettlementLatestEnd, SETTLEMENT_FILE, splitRangeOverlap, periodsMissing, isPeriodCode, chunk, retryDelayMs, bytesToBase64, base64ToBytes, basename, toIsoDay, fromIsoDay, retryTabsBusy, TabsBusy,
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

test('chia khoảng tra cứu đối soát: mỗi đoạn tối đa 28 ngày, gối nhau 4 ngày, phủ kín khoảng', () => {
  const parts = splitRangeOverlap(parseVnDate('01/06/2026'), parseVnDate('30/08/2026'));
  assert.deepEqual(parts.map((p) => `${fmtVnDate(p.from)}-${fmtVnDate(p.to)}`),
    ['01/06/2026-28/06/2026', '25/06/2026-22/07/2026', '19/07/2026-15/08/2026', '12/08/2026-30/08/2026']);
  for (const p of parts) assert.ok((p.to - p.from) / 86400000 + 1 <= 28);
  for (let i = 1; i < parts.length; i++) assert.ok(parts[i].from <= new Date(parts[i - 1].to.getTime() + 86400000 * 4), 'gối nhau, không hở');
  assert.equal(splitRangeOverlap(parseVnDate('06/11/2026'), parseVnDate('10/11/2026')).length, 1);
  assert.throws(() => splitRangeOverlap(parseVnDate('10/11/2026'), parseVnDate('06/11/2026')));
  assert.throws(() => splitRangeOverlap(parseVnDate('01/01/2026'), parseVnDate('01/03/2026'), 5, 5));
});

test('chỉ lấy mã kỳ đúng dạng mà adh chưa có, không trùng', () => {
  assert.equal(isPeriodCode('024LC29229-20261216-1217'), true);
  assert.equal(isPeriodCode('Tổng'), false);
  assert.equal(isPeriodCode(''), false);
  const listed = ['024LC29229-20261216-1217', ' 024LC29229-20261214-1215 ', '024LC29229-20261216-1217', 'abc', '024LC29229-20261211-1213'];
  assert.deepEqual(periodsMissing(listed, new Set(['024LC29229-20261211-1213'])),
    ['024LC29229-20261216-1217', '024LC29229-20261214-1215']);
});

test('chia danh sách thành các lô', () => {
  assert.deepEqual(chunk([1, 2, 3, 4, 5], 2), [[1, 2], [3, 4], [5]]);
  assert.deepEqual(chunk([], 60), []);
});

test('thời gian nghỉ trước lần thử lại J&T tăng dần rồi giữ nguyên', () => {
  assert.equal(retryDelayMs(1), 5000);
  assert.equal(retryDelayMs(2), 15000);
  assert.equal(retryDelayMs(3), 30000);
  assert.equal(retryDelayMs(9), 30000);
  assert.equal(retryDelayMs(0), 5000);
});

const BUSY = 'Tabs cannot be edited right now (user may be dragging a tab).';

test('trình duyệt bận sửa tab: chờ rồi thử lại tới khi được', async () => {
  let n = 0; let waits = 0;
  const r = await retryTabsBusy(async () => { if (++n < 4) throw new Error(BUSY); return 'ok'; }, { pause: async () => { waits++; } });
  assert.equal(r, 'ok');
  assert.equal(waits, 3);
});

test('trình duyệt bận mãi: dừng với lời báo tiếng Việt; lỗi khác thì ném ngay', async () => {
  let n = 0;
  await assert.rejects(retryTabsBusy(async () => { n++; throw new Error(BUSY); }, { tries: 3, pause: async () => {} }),
    (e) => e instanceof TabsBusy && /Trình duyệt đang bận/.test(e.message));
  assert.equal(n, 3);
  n = 0;
  await assert.rejects(retryTabsBusy(async () => { n++; throw new Error('No tab with id: 5'); }), /No tab with id/);
  assert.equal(n, 1);
});

test('panel.js và background.js không gọi thẳng thao tác đổi tab (phải qua chỗ thử lại)', () => {
  const read = (f) => readFileSync(new URL(`../${f}`, import.meta.url), 'utf8');
  assert.doesNotMatch(read('panel.js'), /chrome\.tabs\.(create|update|reload|remove)\(/);
  assert.doesNotMatch(read('background.js'), /(?<!\(\) => )chrome\.tabs\.(create|update|reload|remove)\(/);
});
