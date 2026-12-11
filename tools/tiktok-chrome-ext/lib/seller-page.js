// Các hàm chạy TRONG tab TikTok Seller Center đã đăng nhập (chrome.scripting.executeScript, world MAIN).
// Mỗi hàm phải tự đủ (không dùng biến ngoài) vì được chuyển sang trang TikTok dưới dạng mã.
// Extension chỉ: đọc trạng thái trang (không đọc nội dung đơn), bấm nút "Xuất", nút xác nhận trong hộp thoại xuất, và nút "Tải xuống" của file vừa xuất.
// Không đăng nhập, không gõ mật khẩu hay mã xác minh, không giải captcha, không sửa/hủy/in đơn, không gọi API riêng của TikTok.

/**
 * Cài bộ bắt file. Link tải file xuất của TikTok chỉ dùng ĐƯỢC MỘT LẦN (`use-disposable=1`, lần hai trả 400 "out of use times"),
 * nên khi trang bấm một thẻ <a> tải file (thẻ có thuộc tính download, hoặc link .csv/.xlsx/oec_trade_order_export) thì bộ bắt:
 *  - KHÔNG để trình duyệt tự tải (file có tên, số điện thoại, địa chỉ người mua sẽ rơi xuống ổ đĩa và dùng mất lượt của link);
 *  - tự tải link đó đúng MỘT lần ngay trong tab TikTok (cùng origin, cùng cookie) và giữ file trong bộ nhớ;
 *  - Blob do trang tạo (URL.createObjectURL) cũng được giữ trong bộ nhớ và không cho rơi xuống ổ đĩa.
 */
export function sellerInstall() {
  if (window.__adhTtCap) return true;
  const cap = { items: [], blobs: new Map(), errors: [], pending: 0, seen: new Set() };
  window.__adhTtCap = cap;
  const origCreate = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    const u = origCreate.apply(this, arguments);
    if (obj instanceof Blob) cap.blobs.set(u, obj);
    return u;
  };
  const isExportLink = (a) => /^https?:/.test(a.href)
    && (a.hasAttribute('download') || /\.(csv|xlsx)([?&#]|$)/i.test(a.href) || /oec_trade_order_export/.test(a.href));
  /** true nếu bộ bắt đã nhận việc tải (người gọi KHÔNG được bấm thật nữa). */
  const take = (a) => {
    try {
      const blob = cap.blobs.get(a.href);
      if (blob) {
        if (!cap.items.some((i) => i.blob === blob)) cap.items.push({ name: a.download || '', blob, taken: false });
        return true;
      }
      if (!isExportLink(a)) return false;
      if (cap.seen.has(a.href)) return true; // không bao giờ dùng link một lần hai lần
      cap.seen.add(a.href);
      cap.pending++;
      const name = a.download || '';
      fetch(a.href, { credentials: 'include' })
        .then(async (r) => {
          if (!r.ok) throw new Error(`mã ${r.status}`);
          const blob = await r.blob();
          const cd = (r.headers && r.headers.get('content-disposition')) || '';
          const m = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(cd);
          cap.items.push({ name: name || (m ? decodeURIComponent(m[1]) : ''), blob, taken: false });
        })
        .catch((e) => { cap.errors.push(String((e && e.message) || e)); })
        .finally(() => { cap.pending--; });
      return true;
    } catch (e) { return false; }
  };
  const origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () { if (take(this)) return undefined; return origClick.apply(this, arguments); };
  const origDispatch = EventTarget.prototype.dispatchEvent;
  EventTarget.prototype.dispatchEvent = function (ev) {
    if (this instanceof HTMLAnchorElement && ev && ev.type === 'click' && take(this)) return true;
    return origDispatch.apply(this, arguments);
  };
  return true;
}

/** Lấy file mới bắt được (mỗi file một lần): { files: [{ name, size, b64 }], errors: [chữ ngắn], pending: số file đang tải }. */
export async function sellerDrain() {
  const cap = window.__adhTtCap;
  if (!cap) return { files: [], errors: [], pending: 0 };
  const files = [];
  for (const it of cap.items) {
    if (it.taken) continue;
    it.taken = true;
    const b64 = await new Promise((resolve, reject) => {
      const fr = new FileReader();
      fr.onload = () => resolve(String(fr.result).split(',')[1] || '');
      fr.onerror = () => reject(fr.error);
      fr.readAsDataURL(it.blob);
    });
    files.push({ name: it.name, size: it.blob.size, b64 });
  }
  const errors = cap.errors.splice(0);
  return { files, errors, pending: cap.pending };
}

/**
 * Trạng thái trang Seller Center: 'captcha' | 'login' | 'verify' | 'orders' | 'other'.
 * Chỉ trả loại trang, đường dẫn và vài chữ NGẮN trên nút (để biết giao diện đã đổi thành gì); không đọc hay trả nội dung đơn.
 */
export function sellerState() {
  const visible = (el) => {
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    const cs = getComputedStyle(el);
    return cs.visibility !== 'hidden' && cs.display !== 'none' && Number(cs.opacity) !== 0;
  };
  const label = (el) => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().normalize('NFC');
  const path = location.pathname;
  const buttons = [...document.querySelectorAll('button, [role="button"]')].filter(visible).map(label);
  const short = [...new Set(buttons.filter((t) => t && t.length <= 30))].slice(0, 30);
  const captchaEls = [...document.querySelectorAll('[class*="captcha" i], [id*="captcha" i], iframe[src*="captcha" i]')].filter(visible);
  const dialogs = [...document.querySelectorAll('[role="dialog"], [class*="modal" i], [class*="drawer" i]')].filter(visible);
  const dialogText = dialogs.map((d) => (d.innerText || '').slice(0, 400)).join(' ');
  const hasPassword = !!document.querySelector('input[type="password"]') && [...document.querySelectorAll('input[type="password"]')].some(visible);
  const exportBtn = buttons.some((t) => /^(Xuất|Export)( đơn hàng| orders)?$/i.test(t));
  let kind = 'other';
  if (captchaEls.length || /kéo (mảnh|thanh)|trượt|ghép hình|drag the (slider|puzzle)|slide to/i.test(dialogText)) kind = 'captcha';
  else if (/\/login|\/passport|\/account\/login/.test(path) || hasPassword) kind = 'login';
  else if (/mã xác minh|xác minh (danh tính|tài khoản)|verification code|verify (your )?identity/i.test(dialogText)) kind = 'verify';
  else if (exportBtn || /^\/order/.test(path)) kind = 'orders';
  return { url: location.origin + path, kind, hasExport: exportBtn, buttons: short, dialogs: dialogs.length };
}

/**
 * Bấm một nút theo chữ trên nút (không theo lớp CSS, vì TikTok đổi giao diện là mất):
 *  'select-all-tab' thẻ "Tất cả" ở trang đơn hàng (để xuất cả đơn đã gửi, không chỉ tab đang lọc, ví dụ "Chờ vận chuyển")
 *  'open-export'    nút "Xuất" ở trang đơn hàng (ngoài hộp thoại)
 *  'confirm-export' nút xác nhận TRONG hộp thoại/ngăn xuất ("Xuất", "Xác nhận"...)
 *  'download'       nút "Tải xuống" TRONG hộp thoại/ngăn, CHỈ của dòng lịch xuất có giờ trong tên file (yyyy-MM-dd-HH:mm) không cũ hơn
 *                   `since` (mili giây; trừ 2 phút), tức file VỪA xuất. Không bao giờ bấm file cũ trong lịch sử.
 * Không bấm gì khác. Trả { ok, label } hoặc { ok: false, reason, labels }.
 */
export function sellerClick(kind, since, now) {
  const visible = (el) => {
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    const cs = getComputedStyle(el);
    return cs.visibility !== 'hidden' && cs.display !== 'none' && Number(cs.opacity) !== 0;
  };
  const label = (el) => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().normalize('NFC');
  const dialogs = [...document.querySelectorAll('[role="dialog"], [class*="modal" i], [class*="drawer" i]')].filter(visible);
  const inDialog = (el) => dialogs.some((d) => d.contains(el));
  const clickable = [...document.querySelectorAll('button, [role="button"], [role="tab"], a')].filter(visible);
  const rules = {
    'select-all-tab': { re: /^(Tất cả|All)( đơn hàng| orders)?(\s*\(?\d[\d.,]*\)?)?$/i, dialog: false },
    'open-export': { re: /^(Xuất|Export)( đơn hàng| orders)?$/i, dialog: false },
    'confirm-export': { re: /^(Xuất|Export|Xác nhận|Confirm|OK|Xuất đơn hàng|Export orders)$/i, dialog: true },
    download: { re: /^(Tải xuống|Tải về|Download)$/i, dialog: true },
  };
  const rule = rules[kind];
  if (!rule) return { ok: false, reason: `Việc không hỗ trợ: ${kind}.`, labels: [] };
  const labels = [...new Set(clickable.map(label).filter((t) => t && t.length <= 30))].slice(0, 25);
  if (rule.dialog && !dialogs.length) return { ok: false, reason: 'Chưa thấy hộp thoại nào đang mở.', labels };
  const pool = clickable.filter((el) => (rule.dialog ? inDialog(el) : !inDialog(el)) && rule.re.test(label(el)));
  let btn;
  if (kind === 'download') {
    // Mỗi dòng lịch xuất có tên file kèm giờ tạo; chỉ nhận dòng chứa ĐÚNG MỘT giờ và giờ đó từ `since` trở đi (lấy dòng mới nhất).
    const stamp = /(\d{4})-(\d{2})-(\d{2})[ _-](\d{2}):(\d{2})/g;
    const limit = (now ?? Date.now()) + 2 * 60 * 1000;
    let best = null;
    for (const el of pool) {
      for (let row = el.parentElement, depth = 0; row && depth < 8; row = row.parentElement, depth++) {
        const found = [...(row.textContent || '').matchAll(stamp)];
        if (!found.length) continue;
        if (found.length === 1) {
          const m = found[0];
          const ts = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]), Number(m[4]), Number(m[5])).getTime();
          if (ts >= (since ?? Infinity) - 2 * 60 * 1000 && ts <= limit && (!best || ts > best.ts)) best = { el, ts };
        }
        break; // dòng chứa nhiều giờ = đã leo quá lên cả danh sách: bỏ, không đoán
      }
    }
    btn = best?.el;
    if (!btn) return { ok: false, reason: 'Chưa thấy dòng file vừa xuất trong lịch sử xuất.', labels };
  } else {
    // Trong hộp thoại ưu tiên nút chính (class có "primary"), rồi nút nằm cuối (thường là nút xác nhận).
    btn = rule.dialog ? (pool.find((el) => /primary/i.test(el.className)) ?? pool[pool.length - 1]) : pool[0];
  }
  if (!btn) return { ok: false, reason: 'Không thấy nút cần bấm.', labels };
  btn.click();
  return { ok: true, label: label(btn) };
}

/**
 * Hộp thoại xuất đang nói xuất bao nhiêu đơn? Chỉ trả { zero: có chữ "0 đơn"/"(0)" hay không, selected: đã chọn phạm vi nào (chữ ngắn) },
 * không đọc gì khác. Dùng để dừng khi bộ lọc đang 0 đơn (TikTok sẽ không tạo file mới và file cũ trong lịch sử KHÔNG được lấy thay).
 */
export function sellerExportScope() {
  const visible = (el) => { const r = el.getBoundingClientRect(); return r.width >= 2 && r.height >= 2; };
  const dialogs = [...document.querySelectorAll('[role="dialog"], [class*="modal" i], [class*="drawer" i]')].filter(visible);
  // Hộp thoại có nhiều lựa chọn phạm vi, mỗi lựa chọn ghi số đơn riêng, ví dụ "Đơn hàng đã lọc (3878 đơn hàng)" và
  // "Tất cả đơn hàng đang chờ vận chuyển (0 đơn hàng)". Chỉ lựa chọn ĐANG CHỌN mới quyết định có đơn hay không.
  const COUNT = /\(\s*(\d[\d.,]*)\s*(?:đơn hàng|đơn|orders?)\s*\)/gi;
  const matches = (t) => [...t.matchAll(COUNT)];
  const norm = (t) => (t || '').replace(/\s+/g, ' ').trim();
  const options = [];
  for (const d of dialogs) {
    for (const el of d.querySelectorAll('*')) {
      const t = norm(el.textContent);
      if (!t || t.length > 120 || matches(t).length !== 1) continue;
      // Chỉ lấy phần tử nhỏ nhất chứa đúng một số đơn (con của nó không chứa nữa).
      if ([...el.children].some((c) => matches(norm(c.textContent)).length === 1)) continue;
      const row = el.closest('label, [role="radio"], [role="option"], [class*="radio" i]') || el.parentElement || el;
      const ON = /(^|[\s_-])(checked|selected|active)([\s_-]|$)/i;
      const classes = [row, ...row.querySelectorAll('*')].map((n) => String(n.getAttribute?.('class') || ''));
      const checked = !!(row.querySelector('input:checked') || row.getAttribute('aria-checked') === 'true'
        || row.querySelector('[aria-checked="true"]') || classes.some((c) => ON.test(c)));
      const num = Number(matches(t)[0][1].replace(/[.,]/g, ''));
      if (!options.some((o) => o.label === t)) options.push({ label: t, count: num, checked });
    }
  }
  const selected = options.filter((o) => o.checked);
  // Có lựa chọn đang chọn: 0 đơn khi tất cả lựa chọn đó là 0. Không đọc được lựa chọn nào đang chọn: chỉ coi là 0 đơn khi MỌI lựa chọn đều 0.
  const zero = selected.length ? selected.every((o) => o.count === 0) : (options.length > 0 && options.every((o) => o.count === 0));
  return { dialogs: dialogs.length, zero, selected: selected.map((o) => o.label).slice(0, 5), options: options.map((o) => `${o.label}${o.checked ? ' [chọn]' : ''}`).slice(0, 6) };
}
