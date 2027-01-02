// Hàm thuần dùng chung (không đụng DOM hay chrome.*), có test ở test/util.test.mjs.

export const DEFAULT_ADH_URL = 'https://adh.43-134-105-89.sslip.io';
export const JT_ORIGIN = 'https://khachhang.jtexpress.vn';
export const JT_ORDERS_URL = `${JT_ORIGIN}/orderTable`;
/** Trang "Dòng tiền", có mục "Lịch sử đối soát" với nút Tải về ở từng kỳ. */
export const JT_CASHFLOW_URL = `${JT_ORIGIN}/cashFlow`;
/** Lịch "Chu kỳ đối soát" của J&T chỉ cho chọn tối đa khoảng 31 ngày; dùng 28 ngày cho chắc. */
export const JT_PERIOD_SPAN_DAYS = 28;
/** Mỗi kỳ đối soát dài chừng 2 đến 3 ngày: các khoảng tra cứu gối nhau 4 ngày để kỳ nằm vắt giữa hai khoảng không bị sót. */
export const JT_PERIOD_OVERLAP_DAYS = 4;
/** Ngày bắt đầu gợi ý khi tự lấy đối soát: từ lúc cửa hàng chuyển hẳn sang J&T (các đơn J&T tháng 6 trở đi cần đối soát để biết đã giao). */
export const SETTLE_DEFAULT_FROM = '2026-06-01';
/**
 * Số file đối soát gửi lên adh mỗi lần. Backend cho tối đa 60 (SettlementImportService.MAX_FILES_PER_BATCH) nhưng
 * máy chủ web từ chối (HTTP 413) khi một yêu cầu có quá nhiều phần file; đã thử thật 18/12/2026: 10 file qua, 60 file bị từ chối.
 */
export const SETTLE_BATCH_FILES = 10;
/** J&T chỉ cho lọc tối đa 31 ngày và xuất tối đa 500 đơn mỗi lần. */
export const JT_MAX_DAYS = 31;
export const JT_MAX_ROWS = 500;
/** Tên file đối soát J&T tải về: "<mã khách>-<yyyyMMdd>-<MMdd>.xlsx". */
export const SETTLEMENT_FILE = /^[A-Za-z0-9]+-\d{8}-\d{4}\.xlsx$/;

const VN_DATE = /(\d{2})\/(\d{2})\/(\d{4})/g;

/** "dd/MM/yyyy" -> Date (giữa trưa, tránh lệch múi giờ). */
export function parseVnDate(s) {
  const m = /^(\d{2})\/(\d{2})\/(\d{4})$/.exec(String(s).trim());
  if (!m) throw new Error(`Ngày "${s}" không đúng dạng dd/MM/yyyy.`);
  return new Date(Number(m[3]), Number(m[2]) - 1, Number(m[1]), 12);
}

export function fmtVnDate(d) {
  const p = (n) => String(n).padStart(2, '0');
  return `${p(d.getDate())}/${p(d.getMonth() + 1)}/${d.getFullYear()}`;
}

/** Date -> "yyyy-MM-dd" cho ô <input type=date>. */
export function toIsoDay(d) {
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

/** "yyyy-MM-dd" -> Date giữa trưa. */
export function fromIsoDay(s) {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s || '');
  if (!m) throw new Error('Hãy chọn đủ ngày.');
  return new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]), 12);
}

export function addDays(d, n) {
  const r = new Date(d);
  r.setDate(r.getDate() + n);
  return r;
}

export function daysBetween(a, b) {
  return Math.round((b - a) / 86400000);
}

/** Chia khoảng ngày (gồm cả hai đầu) thành các đoạn không quá maxDays ngày. */
export function splitRange(from, to, maxDays = JT_MAX_DAYS) {
  if (to < from) throw new Error('Ngày kết thúc trước ngày bắt đầu.');
  const out = [];
  let start = from;
  for (;;) {
    const end = addDays(start, maxDays - 1);
    if (end >= to) { out.push({ from: start, to }); break; }
    out.push({ from: start, to: end });
    start = addDays(end, 1);
  }
  return out;
}

/**
 * Chia khoảng ngày (gồm cả hai đầu) thành các đoạn không quá `span` ngày, mỗi đoạn gối `overlap` ngày với đoạn trước
 * (kỳ nằm vắt giữa hai đoạn vẫn lọt vào ít nhất một đoạn). Mã kỳ trùng giữa các đoạn do người gọi loại.
 */
export function splitRangeOverlap(from, to, span = JT_PERIOD_SPAN_DAYS, overlap = JT_PERIOD_OVERLAP_DAYS) {
  if (to < from) throw new Error('Ngày kết thúc trước ngày bắt đầu.');
  if (overlap >= span) throw new Error('Số ngày gối phải nhỏ hơn độ dài mỗi đoạn.');
  const out = [];
  let start = from;
  for (;;) {
    const end = addDays(start, span - 1);
    if (end >= to) { out.push({ from: start, to }); break; }
    out.push({ from: start, to: end });
    start = addDays(end, 1 - overlap);
  }
  return out;
}

/** Chia đôi một khoảng ngày (khi vượt 500 đơn); null nếu đã chỉ còn một ngày. */
export function halveRange(from, to) {
  const n = daysBetween(from, to);
  if (n < 1) return null;
  const mid = addDays(from, Math.floor(n / 2));
  return [{ from, to: mid }, { from: addDays(mid, 1), to }];
}

/** Lấy các ngày "dd/MM/yyyy" từ một đoạn chữ. */
export function datesIn(text) {
  return [...String(text).matchAll(VN_DATE)].map((m) => parseVnDate(m[0]));
}

/** Đọc "Hiển thị: N đơn hàng" trên trang J&T; null nếu chưa có. */
export function parseShownCount(text) {
  const m = /Hiển thị:\s*([\d.,]+)\s*đơn hàng/.exec(String(text));
  return m ? Number(m[1].replace(/[.,]/g, '')) : null;
}

/** Đọc "(N)" ở nhãn nút tải; null nếu nhãn không có số. */
export function parseExportCount(label) {
  const m = /\(([\d.,]+)\)/.exec(String(label));
  return m ? Number(m[1].replace(/[.,]/g, '')) : null;
}

/** Đọc "Kỳ mới nhất đã nhập kết thúc ngày dd/MM/yyyy"; null nếu chưa nhập kỳ nào. */
export function parseSettlementLatestEnd(text) {
  const m = /Kỳ mới nhất đã nhập kết thúc ngày\s+(\d{2}\/\d{2}\/\d{4})/.exec(String(text));
  return m ? m[1] : null;
}

/** Mã kỳ đối soát có đúng dạng "<mã khách>-yyyyMMdd-MMdd" (cũng là tên file J&T tải về, bỏ đuôi .xlsx) không. */
export function isPeriodCode(code) {
  return SETTLEMENT_FILE.test(`${String(code || '').trim()}.xlsx`);
}

/** Các mã kỳ J&T đang hiện mà adh CHƯA có, giữ thứ tự, không trùng. */
export function periodsMissing(listed, have) {
  const seen = new Set(have);
  const out = [];
  for (const raw of listed) {
    const code = String(raw || '').trim();
    if (!isPeriodCode(code) || seen.has(code)) continue;
    seen.add(code);
    out.push(code);
  }
  return out;
}

/** Tách danh sách file thành các lô không quá `size` file (mỗi lần gửi lên adh chỉ một lô nhỏ). */
export function chunk(list, size) {
  const out = [];
  for (let i = 0; i < list.length; i += size) out.push(list.slice(i, i + size));
  return out;
}

/**
 * Thời gian nghỉ (ms) trước lần thử lại thứ `attempt` (bắt đầu từ 1) khi J&T tải chậm hoặc từ chối: 5s, 15s, 30s, rồi 30s.
 * Nghỉ lâu dần để J&T hết quá tải thay vì dồn dập thêm yêu cầu.
 */
export function retryDelayMs(attempt) {
  return [5000, 15000, 30000][Math.min(Math.max(attempt, 1), 3) - 1];
}

export function basename(path) {
  return String(path || '').split(/[\\/]/).pop();
}

export function bytesToBase64(bytes) {
  let bin = '';
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
  return btoa(bin);
}

export function base64ToBytes(b64) {
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

/** Tìm kiếm Gmail mặc định cho thư OTP của J&T; sửa được trong bảng điều khiển. */
export const DEFAULT_GMAIL_QUERY = '(jtexpress OR "J&T") newer_than:1d';
export const DEFAULT_DAILY_TIME = '07:30';

const EMAIL = /[^\s@<>()]+@[^\s@<>()]+\.[a-z]{2,}/i;

/** Địa chỉ tìm thư trong ĐÚNG tài khoản Gmail (authuser); chưa biết email thì dùng tài khoản đầu tiên. */
export function gmailSearchUrl(account, query) {
  const base = account ? `https://mail.google.com/mail/u/?authuser=${encodeURIComponent(account)}` : 'https://mail.google.com/mail/u/0/';
  return `${base}#search/${encodeURIComponent(query)}`;
}

/** Tiêu đề tab Gmail có dạng "... - email - Gmail": 'match' | 'other' | 'unknown' (chưa tải xong). */
export function gmailAccountState(title, account) {
  const parts = String(title || '').split(' - ');
  const email = parts.length >= 3 ? EMAIL.exec(parts[parts.length - 2])?.[0] : null;
  if (!email) return 'unknown';
  return email.toLowerCase() === String(account).toLowerCase() ? 'match' : 'other';
}

/** Mã OTP đầu tiên trong các thư mới mà chưa điền lần nào (mã đã điền thì J&T đã từ chối hoặc đã hết hạn). */
export function pickNewOtp(texts, tried) {
  for (const text of texts ?? []) {
    const code = isJtOtpMail(text) ? extractOtp(text) : null;
    if (code && !tried.has(code)) return code;
  }
  return null;
}

/** Chỉ thư OTP của chính J&T. Câu tìm Gmail còn bắt cả thư khác nhắc tới J&T (ví dụ thư GitHub) có sẵn dãy số. */
export function isJtOtpMail(text) {
  return /^\s*\[J&T Express\]\s*Mã xác thực/i.test(String(text).normalize('NFC'));
}

/** Lấy mã OTP (4 đến 8 chữ số) từ tiêu đề/đoạn trích thư; ưu tiên dãy số đứng gần chữ OTP/mã. Null nếu không có. */
export function extractOtp(text) {
  const t = String(text);
  const near = /(?:otp|mã)[^\d]{0,40}(?<!\d)(\d{4,8})(?!\d)/i.exec(t);
  if (near) return near[1];
  const any = /(?<!\d)(\d{4,8})(?!\d)/.exec(t);
  return any ? any[1] : null;
}

/**
 * Chạy tự động có được tự xác nhận nhập không? Chỉ khi bản xem trước "sạch":
 * có dòng hợp lệ, 0 dòng lỗi, không có trạng thái chưa rõ nghĩa, không chạm giới hạn 500 dòng của J&T.
 * Không sạch thì để nguyên chờ người xem.
 */
export function autoCommitVerdict(preview) {
  const card = (re) => preview.cards.find((c) => re.test(c.label))?.value ?? 0;
  if (!preview.canCommit) return { ok: false, reason: 'adh không cho xác nhận bản xem trước này.' };
  if (card(/hợp lệ/) === 0) return { ok: false, reason: 'Không có dòng hợp lệ nào.' };
  if (card(/lỗi/i) > 0) return { ok: false, reason: `Có ${card(/lỗi/i)} dòng lỗi.` };
  const bad = preview.notices.find((n) => /chưa rõ nghĩa|có đúng \d+ dòng|trùng mã vận đơn/i.test(n));
  if (bad) return { ok: false, reason: bad.slice(0, 140) };
  return { ok: true, reason: '' };
}

/** Lần chạy tiếp theo của lịch hằng ngày "HH:MM" tính từ now (timestamp ms). */
export function nextRunAt(hhmm, now = Date.now()) {
  const m = /^(\d{2}):(\d{2})$/.exec(hhmm || '');
  if (!m || Number(m[1]) > 23 || Number(m[2]) > 59) throw new Error('Giờ phải dạng HH:MM (ví dụ 07:30).');
  const d = new Date(now);
  d.setHours(Number(m[1]), Number(m[2]), 0, 0);
  if (d.getTime() <= now) d.setDate(d.getDate() + 1);
  return d.getTime();
}

export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Trình duyệt vẫn từ chối sửa tab sau khi đã chờ và thử lại. */
export class TabsBusy extends Error {}

/** Trình duyệt từ chối sửa tab trong lúc người dùng đang kéo hoặc giữ tab: lỗi tạm thời. */
export const isTabsBusy = (e) => /cannot be edited right now|user may be dragging/i.test(String(e?.message ?? e));

/** Chạy một thao tác tab; trình duyệt đang bận thì chờ rồi thử lại (mặc định khoảng 15 giây). Lỗi khác thì ném ngay. */
export async function retryTabsBusy(fn, { tries = 30, wait = 500, pause = sleep } = {}) {
  for (let i = 1; ; i++) {
    try {
      return await fn();
    } catch (e) {
      if (!isTabsBusy(e)) throw e;
      if (i >= tries) throw new TabsBusy('Trình duyệt đang bận (có thể bạn đang kéo hoặc giữ chuột trên một tab) nên không đổi tab được. Thả chuột ra rồi chạy lại.');
      await pause(wait);
    }
  }
}

/** J&T đá về trang đăng nhập giữa chừng (phiên cũ: trang vẫn hiện như đã đăng nhập tới khi tra cứu). */
export class JtLoggedOut extends Error {}

/** Giờ Việt Nam dạng "yyyy-MM-dd HH:mm:ss" (cùng dạng cột "Ngày đề xuất" của J&T), lùi `backMs` mili giây. */
export function vnStamp(date = new Date(), backMs = 0) {
  return new Date(date.getTime() - backMs).toLocaleString('sv-SE', { timeZone: 'Asia/Ho_Chi_Minh' });
}

/** Tab J&T đã chuyển sang trang khác (không phải J&T) trong lúc extension đang chờ. */
export class JtTabLeft extends Error {}

/** Câu báo khi tab J&T đã đi nơi khác. Chỉ ghi tên miền, không ghi đường dẫn hay tham số (có thể chứa mã ký). */
export function tabLeftMessage(url) {
  let host = '';
  try { host = new URL(url).hostname; } catch { host = ''; }
  const where = host ? `sang ${host}` : 'sang một trang khác';
  return `Tab J&T đã chuyển ${where} trong lúc extension đang chờ, nên dừng để tránh đọc nhầm trang. Hãy đóng các tab lạ, để tab J&T ở yên trên J&T rồi chạy lại.`;
}

/**
 * Trong ngăn "Trung tâm tải xuống": dòng xuất đơn hàng MỚI do lần bấm vừa rồi tạo ra.
 * Dòng mới = giờ đề xuất chưa có trước khi bấm (DOM không có id bản ghi). Nhiều dòng mới thì lấy dòng muộn nhất.
 * rows: [{ time, name, status, canDownload }]; beforeTimes: Set các giờ đã có trước khi bấm.
 * notBefore: giờ Việt Nam "yyyy-MM-dd HH:mm:ss" sớm nhất chấp nhận (chặn nhận nhầm dòng cũ nếu bảng chưa tải xong lúc chụp trước khi bấm).
 */
export function pickNewExportRow(rows, beforeTimes, notBefore = '') {
  const fresh = rows.filter((r) => !beforeTimes.has(r.time) && r.time >= notBefore && /đơn/i.test(r.name || ''));
  fresh.sort((a, b) => b.time.localeCompare(a.time));
  return fresh[0] ?? null;
}

/** Chạy step(); nếu bị J&T đăng xuất giữa chừng thì đăng nhập lại rồi chạy lại, tối đa `max` lần. */
export async function retryAfterLogout(step, relogin, max = 2) {
  for (let tried = 0; ; tried++) {
    try {
      return await step();
    } catch (e) {
      if (!(e instanceof JtLoggedOut) || !relogin || tried >= max) throw e;
      await relogin();
    }
  }
}
