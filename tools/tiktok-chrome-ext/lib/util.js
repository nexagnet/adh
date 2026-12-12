// Hàm thuần dùng chung (không đụng DOM hay chrome.*), có test ở test/.

export const DEFAULT_ADH_URL = 'https://adh.43-134-105-89.sslip.io';
export const SELLER_ORIGIN = 'https://seller-vn.tiktok.com';
export const SELLER_ORDERS_URL = `${SELLER_ORIGIN}/order`;
export const DEFAULT_DAILY_TIME = '07:45';
/** Mặc định lấy đơn của bao nhiêu ngày gần nhất (nhập lại đơn đã có không bị trùng: adh ghi đè theo mã vận đơn). */
export const DEFAULT_DAYS = 30;

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Cần người xử lý (đăng nhập, captcha, xác minh, giao diện lạ): dừng và báo, không thử mãi. */
export class NeedsHuman extends Error {}

/** Chrome từ chối sửa tab trong lúc người dùng đang kéo thả tab ("Tabs cannot be edited right now"): chờ rồi thử lại. */
export const isTabsBusy = (e) => /cannot be edited right now|user may be dragging/i.test(String(e?.message ?? e));
export async function retryTabsBusy(fn, { tries = 8, wait = 400 } = {}) {
  for (let i = 0; ; i++) {
    try { return await fn(); } catch (e) {
      if (!isTabsBusy(e) || i >= tries - 1) throw e;
      await sleep(wait);
    }
  }
}

export function base64ToBytes(b64) {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

/** Lần chạy tiếp theo của lịch hằng ngày "HH:MM" tính từ now (timestamp ms). */
export function nextRunAt(hhmm, now = Date.now()) {
  const m = /^(\d{2}):(\d{2})$/.exec(hhmm || '');
  if (!m || Number(m[1]) > 23 || Number(m[2]) > 59) throw new Error('Giờ phải dạng HH:MM (ví dụ 07:45).');
  const d = new Date(now);
  d.setHours(Number(m[1]), Number(m[2]), 0, 0);
  if (d.getTime() <= now) d.setDate(d.getDate() + 1);
  return d.getTime();
}

export function fmtVnDate(d) {
  const p = (n) => String(n).padStart(2, '0');
  return `${p(d.getDate())}/${p(d.getMonth() + 1)}/${d.getFullYear()}`;
}

/** "yyyyMMdd" cho tên file. */
export function compactDay(d) {
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}`;
}

export function addDays(d, n) {
  const r = new Date(d);
  r.setDate(r.getDate() + n);
  return r;
}

// ---------- đoán và giữ lại đúng bốn cột ----------

/** Chuẩn hóa tiêu đề về dạng so khớp (giống StatusKey.of của adh): bỏ dấu, chữ thường, gộp khoảng trắng. */
export function foldKey(s) {
  return String(s ?? '')
    .normalize('NFD').replace(/\p{M}+/gu, '')
    .replace(/[đð]/g, 'd').replace(/[ĐÐ]/g, 'D')
    .toLowerCase().trim().replace(/\s+/g, ' ');
}

/** Bốn cột adh đọc (khớp TikTokImportService.Field); extension chỉ giữ đúng các cột này, mọi cột khác (người mua, địa chỉ...) bị bỏ. */
export const FIELDS = [
  { key: 'TRACKING_NO', required: true, synonyms: ['tracking id', 'tracking number', 'tracking no', 'ma van don', 'tracking', 'van don'] },
  { key: 'PRODUCT_NAME', required: true, synonyms: ['product name', 'ten san pham', 'san pham', 'item name'] },
  { key: 'SKU', required: false, synonyms: ['seller sku', 'sku nguoi ban', 'ma sku nguoi ban', 'sku id', 'ma sku', 'sku'] },
  { key: 'VARIATION', required: false, synonyms: ['variation', 'phan loai hang', 'phan loai'] },
];

/** Cột của người mua: không bao giờ được chọn, kể cả khi tiêu đề chứa từ khóa của cột khác. */
export function isBuyerColumn(key) {
  return /buyer|nguoi mua|recipient|nguoi nhan|phone|dien thoai|address|dia chi/.test(key);
}

/** Đoán chỉ số cột cho từng trường: ưu tiên khớp chính xác theo thứ tự từ khóa, sau đó mới "chứa từ khóa". */
export function guessColumns(headers) {
  const keys = headers.map(foldKey);
  const out = {};
  for (const f of FIELDS) {
    let idx = -1;
    for (const syn of f.synonyms) {
      idx = keys.findIndex((k) => k === syn);
      if (idx >= 0) break;
    }
    if (idx < 0) {
      for (const syn of f.synonyms) {
        idx = keys.findIndex((k) => k.includes(syn) && !isBuyerColumn(k));
        if (idx >= 0) break;
      }
    }
    if (idx >= 0) out[f.key] = idx;
  }
  return out;
}

/** Dòng tiêu đề: dòng đầu (trong 20 dòng đầu) đoán được cả cột mã vận đơn lẫn tên sản phẩm/SKU. */
export function findHeaderRow(rows) {
  for (let i = 0; i < Math.min(rows.length, 20); i++) {
    const g = guessColumns(rows[i] ?? []);
    if (g.TRACKING_NO !== undefined && (g.PRODUCT_NAME !== undefined || g.SKU !== undefined)) return i;
  }
  return -1;
}

/**
 * Rút bảng đã đọc xuống đúng các cột adh cần. Mọi cột khác (tên, số điện thoại, địa chỉ người mua...) bị bỏ NGAY TRONG TRÌNH DUYỆT,
 * không bao giờ gửi tới adh. Trả { rows: [tiêu đề, ...dữ liệu], columns: [tên cột giữ lại], dropped } hoặc ném lỗi.
 */
export function stripToNeeded(rows) {
  const h = findHeaderRow(rows);
  if (h < 0) {
    throw new NeedsHuman('Không nhận ra cột Mã vận đơn (Tracking ID) và Tên sản phẩm trong file TikTok (TikTok có thể đã đổi tên cột). Chưa gửi gì cho adh.');
  }
  const header = rows[h];
  const guess = guessColumns(header);
  const used = FIELDS.filter((f) => guess[f.key] !== undefined);
  const out = [used.map((f) => String(header[guess[f.key]]).trim())];
  let dropped = 0;
  for (let r = h + 1; r < rows.length; r++) {
    const row = rows[r] ?? [];
    if (row.every((c) => String(c ?? '').trim() === '')) continue;
    const cells = used.map((f) => String(row[guess[f.key]] ?? '').trim());
    // Dòng mô tả cột (mẫu TikTok có thể kèm một dòng chú thích dưới tiêu đề): mã vận đơn thật không có dấu cách.
    if (/\s/.test(cells[0])) { dropped++; continue; }
    out.push(cells);
  }
  return { rows: out, columns: out[0], dropped };
}

// ---------- CSV ----------

/** Đọc CSV (có thể có BOM, dấu phân cách , ; tab |, ô có ngoặc kép). */
export function parseCsv(text) {
  let s = String(text);
  if (s.charCodeAt(0) === 0xFEFF) s = s.slice(1);
  const firstLine = s.split(/\r?\n/).find((l) => l.trim() !== '') ?? '';
  let delim = ',';
  let best = -1;
  for (const c of [',', ';', '\t', '|']) {
    const n = firstLine.split(c).length - 1;
    if (n > best) { best = n; delim = c; }
  }
  const rows = [];
  let row = [];
  let cell = '';
  let quoted = false;
  for (let i = 0; i < s.length; i++) {
    const ch = s[i];
    if (quoted) {
      if (ch === '"') {
        if (s[i + 1] === '"') { cell += '"'; i++; } else quoted = false;
      } else cell += ch;
    } else if (ch === '"') quoted = true;
    else if (ch === delim) { row.push(cell); cell = ''; }
    else if (ch === '\n' || ch === '\r') {
      if (ch === '\r' && s[i + 1] === '\n') i++;
      row.push(cell); rows.push(row); row = []; cell = '';
    } else cell += ch;
  }
  if (cell !== '' || row.length) { row.push(cell); rows.push(row); }
  return rows;
}

export function toCsv(rows) {
  const q = (c) => (/[",\r\n]/.test(c) ? `"${c.replaceAll('"', '""')}"` : c);
  return rows.map((r) => r.map(q).join(',')).join('\r\n') + '\r\n';
}

/** File nhìn như file zip/xlsx (đầu "PK") hay là CSV. */
export function isZip(bytes) {
  return bytes.length > 4 && bytes[0] === 0x50 && bytes[1] === 0x4B && bytes[2] === 3 && bytes[3] === 4;
}

export function decodeUtf8(bytes) {
  return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
}

// ---------- tự xác nhận ----------

/**
 * Chạy tự động có được tự xác nhận nhập không? Chỉ khi bản xem trước "sạch": có dòng hợp lệ và không có dòng lỗi.
 * ("Vận đơn chưa có đơn trong Adh" là bình thường: vận đơn vẫn được lưu và tự nối khi nhập file J&T sau.)
 */
export function autoCommitVerdict(preview) {
  const card = (re) => preview.cards.find((c) => re.test(c.label))?.value ?? 0;
  if (!preview.canCommit) return { ok: false, reason: 'adh không cho xác nhận bản xem trước này.' };
  if (card(/hợp lệ/) === 0) return { ok: false, reason: 'Không có dòng hàng hợp lệ nào.' };
  const bad = preview.notices.find((n) => /dòng lỗi/.test(n.text) && n.bad);
  if (bad) return { ok: false, reason: bad.text.slice(0, 140) };
  return { ok: true, reason: '' };
}

/** Chữ ngắn trên nút/đường dẫn, để ghi vào nhật ký khi không nhận ra giao diện (không bao giờ ghi nội dung đơn). */
export function shortLabels(list, max = 25) {
  return [...new Set(list.map((t) => String(t).replace(/\s+/g, ' ').trim()).filter((t) => t && t.length <= 30))].slice(0, max);
}
