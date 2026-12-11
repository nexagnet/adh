// Các hàm chạy TRONG tab TikTok Seller Center đã đăng nhập (chrome.scripting.executeScript, world MAIN).
// Mỗi hàm phải tự đủ (không dùng biến ngoài) vì được chuyển sang trang TikTok dưới dạng mã.
// Extension chỉ: đọc trạng thái trang (không đọc nội dung đơn), bấm nút "Xuất", nút xác nhận trong hộp thoại xuất, và nút "Tải xuống" của file vừa xuất.
// Không đăng nhập, không gõ mật khẩu hay mã xác minh, không giải captcha, không sửa/hủy/in đơn, không gọi API riêng của TikTok.

/** Cài bộ bắt file: ghi lại các Blob và đường dẫn tải mà trang tạo ra khi người (hoặc extension) bấm Xuất/Tải xuống. */
export function sellerInstall() {
  if (window.__adhTtCap) return true;
  const cap = { items: [], urls: [], blobs: new Map() };
  window.__adhTtCap = cap;
  const origCreate = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    const u = origCreate.apply(this, arguments);
    if (obj instanceof Blob) cap.blobs.set(u, obj);
    return u;
  };
  const rec = (a) => {
    try {
      const blob = cap.blobs.get(a.href);
      if (blob) {
        if (!cap.items.some((i) => i.blob === blob)) cap.items.push({ name: a.download || '', blob, taken: false });
      } else if (/^https?:/.test(a.href) && (a.hasAttribute('download') || /\.(csv|xlsx)(\?|$)/i.test(a.href))) {
        if (!cap.urls.some((i) => i.url === a.href)) cap.urls.push({ url: a.href, name: a.download || '', taken: false });
      }
    } catch (e) { /* bỏ qua */ }
  };
  const origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () { rec(this); return origClick.apply(this, arguments); };
  const origDispatch = EventTarget.prototype.dispatchEvent;
  EventTarget.prototype.dispatchEvent = function (ev) {
    if (this instanceof HTMLAnchorElement && ev && ev.type === 'click') rec(this);
    return origDispatch.apply(this, arguments);
  };
  return true;
}

/** Lấy các file/đường dẫn mới bắt được (mỗi cái một lần): { files: [{ name, size, b64 }], urls: [{ url, name }] }. */
export async function sellerDrain() {
  const cap = window.__adhTtCap;
  if (!cap) return { files: [], urls: [] };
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
  const urls = [];
  for (const it of cap.urls) {
    if (it.taken) continue;
    it.taken = true;
    urls.push({ url: it.url, name: it.name });
  }
  return { files, urls };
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
 *  'open-export'    nút "Xuất" ở trang đơn hàng (ngoài hộp thoại)
 *  'confirm-export' nút xác nhận TRONG hộp thoại/ngăn xuất ("Xuất", "Xác nhận"...)
 *  'download'       nút "Tải xuống" TRONG hộp thoại/ngăn (file xuất xong)
 * Không bấm gì khác. Trả { ok, label } hoặc { ok: false, reason, labels }.
 */
export function sellerClick(kind) {
  const visible = (el) => {
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    const cs = getComputedStyle(el);
    return cs.visibility !== 'hidden' && cs.display !== 'none' && Number(cs.opacity) !== 0;
  };
  const label = (el) => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().normalize('NFC');
  const dialogs = [...document.querySelectorAll('[role="dialog"], [class*="modal" i], [class*="drawer" i]')].filter(visible);
  const inDialog = (el) => dialogs.some((d) => d.contains(el));
  const clickable = [...document.querySelectorAll('button, [role="button"], a')].filter(visible);
  const rules = {
    'open-export': { re: /^(Xuất|Export)( đơn hàng| orders)?$/i, dialog: false },
    'confirm-export': { re: /^(Xuất|Export|Xác nhận|Confirm|OK|Xuất đơn hàng|Export orders)$/i, dialog: true },
    download: { re: /^(Tải xuống|Tải về|Download)$/i, dialog: true },
  };
  const rule = rules[kind];
  if (!rule) return { ok: false, reason: `Việc không hỗ trợ: ${kind}.`, labels: [] };
  const labels = [...new Set(clickable.map(label).filter((t) => t && t.length <= 30))].slice(0, 25);
  if (rule.dialog && !dialogs.length) return { ok: false, reason: 'Chưa thấy hộp thoại nào đang mở.', labels };
  const pool = clickable.filter((el) => (rule.dialog ? inDialog(el) : !inDialog(el)) && rule.re.test(label(el)));
  // Trong hộp thoại ưu tiên nút chính (class có "primary"), rồi nút nằm cuối (thường là nút xác nhận).
  const btn = rule.dialog
    ? (pool.find((el) => /primary/i.test(el.className)) ?? pool[pool.length - 1])
    : pool[0];
  if (!btn) return { ok: false, reason: 'Không thấy nút cần bấm.', labels };
  btn.click();
  return { ok: true, label: label(btn) };
}
