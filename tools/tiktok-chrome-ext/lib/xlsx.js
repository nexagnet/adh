// Đọc tối thiểu file .xlsx (zip + XML) thành bảng chuỗi, ngay trong trình duyệt, để bỏ cột người mua TRƯỚC khi gửi cho adh.
// Chỉ đọc sheet đầu tiên. Không chạy macro, không đọc gì ngoài các phần XML cần thiết. Cần DecompressionStream (Chrome 80 trở lên).

const MAX_ENTRY_BYTES = 200 * 1024 * 1024;

const u16 = (b, o) => b[o] | (b[o + 1] << 8);
const u32 = (b, o) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24)) >>> 0;

async function inflateRaw(bytes) {
  const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

/** Danh sách các phần trong zip: { name -> { method, csize, usize, offset } } (đọc từ danh mục trung tâm). */
function zipEntries(b) {
  let eocd = -1;
  for (let i = b.length - 22; i >= Math.max(0, b.length - 22 - 65535); i--) {
    if (u32(b, i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('Không phải file .xlsx hợp lệ.');
  const count = u16(b, eocd + 10);
  let p = u32(b, eocd + 16);
  const out = new Map();
  for (let n = 0; n < count; n++) {
    if (u32(b, p) !== 0x02014b50) throw new Error('File .xlsx bị hỏng (danh mục zip).');
    const method = u16(b, p + 10);
    const csize = u32(b, p + 20);
    const usize = u32(b, p + 24);
    const nameLen = u16(b, p + 28); const extraLen = u16(b, p + 30); const commentLen = u16(b, p + 32);
    const offset = u32(b, p + 42);
    const name = new TextDecoder().decode(b.subarray(p + 46, p + 46 + nameLen));
    out.set(name, { method, csize, usize, offset });
    p += 46 + nameLen + extraLen + commentLen;
  }
  return out;
}

async function readEntry(b, e) {
  if (e.usize > MAX_ENTRY_BYTES) throw new Error('File .xlsx quá lớn để đọc.');
  const o = e.offset;
  if (u32(b, o) !== 0x04034b50) throw new Error('File .xlsx bị hỏng (đầu phần zip).');
  const start = o + 30 + u16(b, o + 26) + u16(b, o + 28);
  const raw = b.subarray(start, start + e.csize);
  if (e.method === 0) return raw;
  if (e.method === 8) return inflateRaw(raw);
  throw new Error('File .xlsx dùng kiểu nén chưa hỗ trợ.');
}

const xml = (bytes) => new DOMParser().parseFromString(new TextDecoder('utf-8').decode(bytes), 'text/xml');

/** "B12" -> chỉ số cột 1 (từ 0). */
export function colIndex(ref) {
  const m = /^([A-Z]+)/.exec(ref || '');
  if (!m) return -1;
  let n = 0;
  for (const ch of m[1]) n = n * 26 + (ch.charCodeAt(0) - 64);
  return n - 1;
}

function textOf(si) {
  // Ghép mọi <t> trực tiếp hoặc trong <r> (chữ định dạng); bỏ phần phiên âm <rPh>.
  let s = '';
  for (const child of si.children) {
    const tag = child.localName || child.tagName;
    if (tag === 't') s += child.textContent;
    else if (tag === 'r') for (const t of child.children) if ((t.localName || t.tagName) === 't') s += t.textContent;
  }
  return s;
}

/** bytes (.xlsx) -> string[][] của sheet đầu tiên (dòng trống ở giữa được giữ để đúng số dòng). */
export async function readXlsx(bytes) {
  const entries = zipEntries(bytes);
  const need = async (name) => {
    const e = entries.get(name);
    return e ? readEntry(bytes, e) : null;
  };
  const sheetName = [...entries.keys()]
    .filter((n) => /^xl\/worksheets\/sheet\d+\.xml$/.test(n))
    .sort((a, c) => Number(/(\d+)\.xml$/.exec(a)[1]) - Number(/(\d+)\.xml$/.exec(c)[1]))[0];
  if (!sheetName) throw new Error('Không thấy bảng tính nào trong file .xlsx.');
  const strings = [];
  const ss = await need('xl/sharedStrings.xml');
  if (ss) for (const si of xml(ss).getElementsByTagName('si')) strings.push(textOf(si));
  const doc = xml(await need(sheetName));
  const rows = [];
  for (const row of doc.getElementsByTagName('row')) {
    const r = Number(row.getAttribute('r')) || rows.length + 1;
    while (rows.length < r - 1) rows.push([]);
    const cells = [];
    let next = 0;
    for (const c of row.getElementsByTagName('c')) {
      const at = colIndex(c.getAttribute('r'));
      const i = at >= 0 ? at : next;
      while (cells.length < i) cells.push('');
      const t = c.getAttribute('t');
      let v = '';
      if (t === 'inlineStr') {
        const is = c.getElementsByTagName('is')[0];
        v = is ? textOf(is) : '';
      } else {
        const ve = c.getElementsByTagName('v')[0];
        const raw = ve ? ve.textContent : '';
        v = t === 's' ? (strings[Number(raw)] ?? '') : raw;
      }
      cells[i] = v;
      next = i + 1;
    }
    rows.push(cells);
  }
  return rows;
}
