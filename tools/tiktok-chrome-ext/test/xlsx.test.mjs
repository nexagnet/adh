import test from 'node:test';
import assert from 'node:assert/strict';
import zlib from 'node:zlib';
import { DOMParser } from 'linkedom';
import { readXlsx, colIndex } from '../lib/xlsx.js';
import { stripToNeeded, toCsv } from '../lib/util.js';

globalThis.DOMParser = DOMParser;

// Dựng file .xlsx giả ngay trong bộ nhớ (repo cấm commit file .xlsx).
function crc32(buf) {
  let c; let crc = 0xFFFFFFFF;
  for (let n = 0; n < buf.length; n++) {
    c = (crc ^ buf[n]) & 0xFF;
    for (let k = 0; k < 8; k++) c = c & 1 ? (c >>> 1) ^ 0xEDB88320 : c >>> 1;
    crc = (crc >>> 8) ^ c;
  }
  return (crc ^ 0xFFFFFFFF) >>> 0;
}
function zip(files) {
  const parts = []; const central = []; let offset = 0;
  for (const [name, content, store] of files) {
    const data = Buffer.from(content, 'utf8');
    const comp = store ? data : zlib.deflateRawSync(data);
    const nameBuf = Buffer.from(name);
    const lh = Buffer.alloc(30);
    lh.writeUInt32LE(0x04034b50, 0); lh.writeUInt16LE(20, 4); lh.writeUInt16LE(store ? 0 : 8, 8);
    lh.writeUInt32LE(crc32(data), 14); lh.writeUInt32LE(comp.length, 18); lh.writeUInt32LE(data.length, 22);
    lh.writeUInt16LE(nameBuf.length, 26);
    parts.push(lh, nameBuf, comp);
    const ch = Buffer.alloc(46);
    ch.writeUInt32LE(0x02014b50, 0); ch.writeUInt16LE(20, 4); ch.writeUInt16LE(20, 6); ch.writeUInt16LE(store ? 0 : 8, 10);
    ch.writeUInt32LE(crc32(data), 16); ch.writeUInt32LE(comp.length, 20); ch.writeUInt32LE(data.length, 24);
    ch.writeUInt16LE(nameBuf.length, 28); ch.writeUInt32LE(offset, 42);
    central.push(ch, nameBuf);
    offset += 30 + nameBuf.length + comp.length;
  }
  const cd = Buffer.concat(central);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(files.length, 8); end.writeUInt16LE(files.length, 10);
  end.writeUInt32LE(cd.length, 12); end.writeUInt32LE(offset, 16);
  return new Uint8Array(Buffer.concat([...parts, cd, end]));
}

const shared = ['Tracking ID', 'Product Name', 'Buyer Name', 'Áo điều hòa', 'Nguyễn Văn Giả', 'Seller SKU'];
const sharedXml = `<?xml version="1.0"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">${
  shared.map((s, i) => (i === 3 ? '<si><r><t>Áo </t></r><r><t>điều hòa</t></r><rPh><t>bỏ</t></rPh></si>' : `<si><t>${s}</t></si>`)).join('')}</sst>`;
const sheetXml = `<?xml version="1.0"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c><c r="E1" t="s"><v>5</v></c></row>
<row r="3"><c r="A3" t="inlineStr"><is><t>JT0000000001</t></is></c><c r="B3" t="s"><v>3</v></c><c r="C3" t="s"><v>4</v></c><c r="E3"><v>12345</v></c></row>
</sheetData></worksheet>`;

const xlsx = (store = false) => zip([
  ['[Content_Types].xml', '<Types/>'],
  ['xl/sharedStrings.xml', sharedXml, store],
  ['xl/worksheets/sheet2.xml', '<worksheet><sheetData><row r="1"><c r="A1"><v>sai</v></c></row></sheetData></worksheet>'],
  ['xl/worksheets/sheet1.xml', sheetXml, store],
]);

test('chỉ số cột từ tham chiếu ô', () => {
  assert.equal(colIndex('A1'), 0); assert.equal(colIndex('Z9'), 25); assert.equal(colIndex('AA3'), 26);
});

for (const store of [false, true]) {
  test(`đọc xlsx (${store ? 'không nén' : 'nén deflate'}): sheet đầu, chuỗi dùng chung, chuỗi trong ô, ô trống, chữ định dạng`, async () => {
    const rows = await readXlsx(xlsx(store));
    assert.deepEqual(rows[0], ['Tracking ID', 'Product Name', 'Buyer Name', '', 'Seller SKU']);
    assert.deepEqual(rows[1], []);
    assert.deepEqual(rows[2], ['JT0000000001', 'Áo điều hòa', 'Nguyễn Văn Giả', '', '12345']);
  });
}

test('từ xlsx tới CSV chỉ còn các cột cần, không còn tên người mua', async () => {
  const s = stripToNeeded(await readXlsx(xlsx()));
  assert.deepEqual(s.columns, ['Tracking ID', 'Product Name', 'Seller SKU']);
  const csv = toCsv(s.rows);
  assert.ok(!csv.includes('Nguyễn Văn Giả'));
  assert.match(csv, /JT0000000001,Áo điều hòa,12345/);
});

test('file không phải zip hay bị hỏng thì báo lỗi', async () => {
  await assert.rejects(readXlsx(new Uint8Array(40)), /xlsx/);
  const bad = xlsx(); bad[bad.length - 4] = 0;
  await assert.rejects(readXlsx(bad.slice(0, 50)), /xlsx/);
});
