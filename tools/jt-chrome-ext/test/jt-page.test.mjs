import { test } from 'node:test';
import assert from 'node:assert/strict';
import { jtExport } from '../lib/jt-page.js';

function page(...labels) {
  const clicked = [];
  const buttons = labels.map((t) => ({ innerText: t, click: () => clicked.push(t) }));
  globalThis.document = { querySelectorAll: () => buttons };
  return clicked;
}

test('bấm nút Xuất theo chữ, không phụ thuộc lớp CSS, kể cả dấu tổ hợp', () => {
  const clicked = page('Tra cứu', 'Xuất (45)'.normalize('NFD'));
  assert.equal(jtExport(45).ok, true);
  assert.equal(clicked.length, 1);
});

test('nút "Tải xuống (N)" của J&T hiện tại, bỏ qua nút không có số đơn', () => {
  const clicked = page('Tải xuống mẫu', 'Tải xuống (45)');
  assert.equal(jtExport(45).ok, true);
  assert.deepEqual(clicked, ['Tải xuống (45)']);
});

test('lệch số đơn thì không bấm', () => {
  const clicked = page('Xuất (20)');
  assert.match(jtExport(45).reason, /không khớp 45 đơn/);
  assert.equal(clicked.length, 0);
});

test('không có nút tải thì báo tên các nút đang có', () => {
  const clicked = page('Tra cứu', 'Kết xuất');
  assert.match(jtExport(45).reason, /Tra cứu \| Kết xuất/);
  assert.equal(clicked.length, 0);
});
