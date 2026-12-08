// Các hàm chạy TRONG tab J&T đã đăng nhập (chrome.scripting.executeScript, world MAIN).
// Mỗi hàm phải tự đủ (không dùng biến ngoài) vì được chuyển sang trang J&T dưới dạng mã.
// Extension chỉ: đọc trạng thái, gõ hai ô ngày, bấm "Tra cứu" (trước là "Tìm kiếm") và bấm "Tải xuống" (trước là "Xuất"). Không đăng nhập, không sửa/hủy/in đơn.

/** Cài bộ bắt file: ghi lại các Blob mà trang J&T tạo ra khi tải file về (xuất đơn, tải đối soát). */
export function jtInstall() {
  if (window.__adhCap) return true;
  const cap = { items: [], blobs: new Map() };
  window.__adhCap = cap;
  const origCreate = URL.createObjectURL;
  URL.createObjectURL = function (obj) {
    const u = origCreate.apply(this, arguments);
    if (obj instanceof Blob) cap.blobs.set(u, obj);
    return u;
  };
  const rec = (a) => {
    try {
      const blob = cap.blobs.get(a.href);
      if (blob && !cap.items.some((i) => i.blob === blob)) cap.items.push({ name: a.download || '', blob, taken: false });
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

/** Lấy các file mới bắt được (mỗi file một lần): [{ name, size, b64 }]. */
export async function jtDrain() {
  const cap = window.__adhCap;
  if (!cap) return [];
  const out = [];
  for (const it of cap.items) {
    if (it.taken) continue;
    it.taken = true;
    const b64 = await new Promise((resolve, reject) => {
      const fr = new FileReader();
      fr.onload = () => resolve(String(fr.result).split(',')[1] || '');
      fr.onerror = () => reject(fr.error);
      fr.readAsDataURL(it.blob);
    });
    out.push({ name: it.name, size: it.blob.size, b64 });
  }
  return out;
}

/** Trạng thái trang đơn hàng J&T: đã đăng nhập chưa, bộ lọc ngày, số đơn, nhãn nút Xuất. */
export function jtState() {
  const inputs = [...document.querySelectorAll('input.ccmvn-range-input')];
  const ro = document.querySelectorAll('input[readonly]');
  const exp = [...document.querySelectorAll('button')].find((b) => /^\s*(Tải xuống|Xuất)\s*\(/.test(b.innerText.normalize('NFC')));
  const shown = /Hiển thị:\s*([\d.,]+)\s*đơn hàng/.exec(document.body.innerText);
  return {
    url: location.href,
    loginPage: location.pathname.startsWith('/login'),
    hasFilter: inputs.length >= 2,
    filterLabel: ro[1] ? ro[1].value : '',
    d0: inputs[0] ? inputs[0].value : '',
    d1: inputs[1] ? inputs[1].value : '',
    count: shown ? Number(shown[1].replace(/[.,]/g, '')) : null,
    exportLabel: exp ? exp.innerText.trim() : '',
  };
}

/** Gõ hai ô ngày "Thời gian tạo" (dd/MM/yyyy) rồi nhấn Enter, giống người gõ. */
export async function jtSetDates(from, to) {
  const inputs = [...document.querySelectorAll('input.ccmvn-range-input')];
  if (inputs.length < 2) return false;
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const key = (el, type) => el.dispatchEvent(new KeyboardEvent(type, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true }));
  for (const [i, v] of [[0, from], [1, to]]) {
    const el = inputs[i];
    el.focus();
    setter.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    key(el, 'keydown'); key(el, 'keyup');
    el.dispatchEvent(new Event('change', { bubbles: true }));
    await wait(250);
  }
  return true;
}

/** Bấm nút tìm: J&T từng gọi là "Tìm kiếm", nay là "Tra cứu" (đã kiểm tra trên J&T thật 02/12/2026). */
export function jtSearch() {
  const btn = [...document.querySelectorAll('button')].find((b) => /Tìm kiếm|Tra cứu/.test(b.innerText));
  if (!btn) return false;
  btn.click();
  return true;
}

/** Bấm nút "Tải xuống (N)" (J&T trước gọi "Xuất (N)", đổi tên, thấy trên J&T thật 08/12/2026) nếu đúng N đơn. */
export function jtExport(expected) {
  // Tìm theo chữ trên nút, không theo màu/lớp CSS (J&T đổi giao diện là mất). Chỉ bấm nút "Tải xuống"/"Xuất" có đúng (N).
  const label = (b) => b.innerText.replace(/\s+/g, ' ').trim().normalize('NFC');
  const all = [...document.querySelectorAll('button')];
  const exports = all.filter((b) => /^(Tải xuống|Xuất) ?\(/.test(label(b)));
  if (!exports.length) {
    // Chỉ ghi chữ ngắn trên nút (để biết J&T đổi thành gì), không ghi nội dung bảng đơn.
    const seen = [...new Set(all.map(label).filter((t) => t && t.length <= 30))].slice(0, 20);
    return { ok: false, reason: `Không thấy nút Tải xuống (các nút đang có: ${seen.join(' | ') || 'không có'}).` };
  }
  const btn = exports.find((b) => label(b).includes(`(${expected})`));
  if (!btn) return { ok: false, reason: `Nút "${label(exports[0])}" không khớp ${expected} đơn.` };
  btn.click();
  return { ok: true, label: label(btn) };
}
