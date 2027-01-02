// Các hàm chạy TRONG tab J&T đã đăng nhập (chrome.scripting.executeScript, world MAIN).
// Mỗi hàm phải tự đủ (không dùng biến ngoài) vì được chuyển sang trang J&T dưới dạng mã.
// Extension chỉ: đọc trạng thái, gõ hai ô ngày, bấm "Tra cứu" (trước là "Tìm kiếm") và bấm "Tải xuống" (trước là "Xuất"). Không đăng nhập, không sửa/hủy/in đơn.

/**
 * Cài bộ bắt file: ghi lại file mà trang J&T đưa cho trình duyệt tải về. Có hai kiểu:
 * 1. Blob do trang tự tạo (cách cũ của J&T: xuất đơn, tải đối soát).
 * 2. Link http(s) của file đã làm sẵn (cách mới từ 02/01/2027: "Trung tâm tải xuống" > "Tải về" tạo thẻ a target=_blank rồi click).
 *    Kiểu này chỉ được ghi khi đã gọi jtArmLinks(true), để các thẻ a khác của trang không bị bắt nhầm.
 * noSave = true: file bắt được KHÔNG rơi xuống thư mục Tải xuống và không mở thẻ mới;
 * mặc định false (hành vi cũ: bắt và vẫn để trình duyệt tải xuống). Gọi lại hàm này để đổi chế độ.
 */
export function jtInstall(noSave) {
  const VERSION = 2;
  if (window.__adhCap && window.__adhCap.v === VERSION) { window.__adhCap.noSave = !!noSave; return true; }
  const cap = { v: VERSION, items: [], links: [], blobs: new Map(), noSave: !!noSave, armed: false };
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
      if (blob) {
        if (!cap.items.some((i) => i.blob === blob)) cap.items.push({ name: a.download || '', blob, taken: false });
        return true;
      }
      if (cap.armed && /^https?:/i.test(a.href || '') && (a.target === '_blank' || a.download)) {
        if (!cap.links.some((l) => l.href === a.href)) cap.links.push({ href: a.href, name: a.download || '', taken: false });
        return true;
      }
      return false;
    } catch (e) { return false; }
  };
  const origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    const captured = rec(this);
    if (captured && cap.noSave) return undefined;
    return origClick.apply(this, arguments);
  };
  const origDispatch = EventTarget.prototype.dispatchEvent;
  EventTarget.prototype.dispatchEvent = function (ev) {
    if (this instanceof HTMLAnchorElement && ev && ev.type === 'click') {
      const captured = rec(this);
      if (captured && cap.noSave) return true;
    }
    return origDispatch.apply(this, arguments);
  };
  return true;
}

/** Bật/tắt việc ghi link file (kiểu mới). Chỉ bật đúng lúc bấm "Tải về". */
export function jtArmLinks(on) {
  const cap = window.__adhCap;
  if (!cap || cap.v !== 2) return false;
  cap.armed = !!on;
  return true;
}

/**
 * Lấy các file mới bắt được (mỗi file một lần): [{ name, size, b64 }].
 * File kiểu link được tải ngay trong trang J&T (credentials 'omit': link đã có chữ ký, gửi kèm cookie thì bị chặn).
 * Chỉ tải link của tên miền jtexpress.vn; tên miền khác thì trả { blockedHost } và KHÔNG tải.
 * Link có chữ ký và hạn dùng: không đưa link ra ngoài hàm này, không ghi vào nhật ký.
 * Lỗi tải thì trả { error } (không chứa link).
 */
export async function jtDrain() {
  const cap = window.__adhCap;
  if (!cap) return [];
  const toB64 = (blob) => new Promise((resolve, reject) => {
    const fr = new FileReader();
    fr.onload = () => resolve(String(fr.result).split(',')[1] || '');
    fr.onerror = () => reject(fr.error);
    fr.readAsDataURL(blob);
  });
  const out = [];
  for (const it of cap.items) {
    if (it.taken) continue;
    it.taken = true;
    out.push({ name: it.name, size: it.blob.size, b64: await toB64(it.blob) });
  }
  for (const l of cap.links || []) {
    if (l.taken) continue;
    l.taken = true;
    let host = '';
    try { host = new URL(l.href).hostname; } catch (e) { out.push({ error: 'Link file của J&T không đọc được.' }); continue; }
    if (!/(^|\.)jtexpress\.vn$/i.test(host)) { out.push({ blockedHost: host }); continue; }
    try {
      const r = await fetch(l.href, { credentials: 'omit' });
      if (!r.ok) { out.push({ error: `Tải file từ J&T lỗi (mã ${r.status}).` }); continue; }
      const blob = await r.blob();
      const head = new Uint8Array(await blob.slice(0, 2).arrayBuffer());
      if (head[0] !== 0x50 || head[1] !== 0x4b) { out.push({ error: 'File J&T trả về không phải file Excel (.xlsx).' }); continue; }
      out.push({ name: l.name, size: blob.size, b64: await toB64(blob) });
    } catch (e) {
      out.push({ error: `Tải file từ J&T lỗi (${e && e.name ? e.name : 'không rõ'}).` });
    }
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

// ---------- "Trung tâm tải xuống" (từ 02/01/2027 J&T xuất file theo hai bước) ----------
// Bấm "Tải xuống (N)" chỉ gửi yêu cầu. File làm xong hiện ở ngăn "Trung tâm tải xuống" (giữ 3 ngày), dòng nào xong có nút "Tải về".
// Extension chỉ: mở/đóng ngăn, bấm "Làm mới" và "Tải về" của đúng dòng mới. Tuyệt đối không bấm "Xóa".

/** Sau khi bấm "Tải xuống (N)" J&T hiện hộp báo thành công. Nút chính của hộp mở Trung tâm tải xuống; nút khác chỉ đóng hộp. */
export function jtDismissExportBox() {
  const vis = (el) => !!el && (el.offsetParent !== null || (typeof el.getClientRects === 'function' && el.getClientRects().length > 0));
  const box = [...document.querySelectorAll('.el-message-box')].find(vis);
  if (!box) return { box: false };
  const norm = (t) => String(t || '').replace(/\s+/g, ' ').trim().normalize('NFC');
  const text = norm(box.querySelector('.el-message-box__message')?.textContent).slice(0, 160);
  const buttons = [...box.querySelectorAll('.el-message-box__btns button')];
  const primary = buttons.find((b) => /el-button--primary|ccmvn-button--primary/.test(b.className));
  const safe = /trung tâm|tải xuống|xem/i.test(`${text} ${primary ? norm(primary.textContent) : ''}`) && !/xóa|hủy/i.test(text);
  const btn = safe && primary ? primary : buttons.find((b) => b !== primary) || buttons[0];
  if (!btn) return { box: true, text, clicked: '' };
  btn.click();
  return { box: true, text, clicked: norm(btn.textContent) };
}

/** Đọc ngăn Trung tâm tải xuống: { open, loading, rows: [{ time, name, status: 'done'|'pending'|'failed', canDownload }] }. */
export function jtDownloadCenterState() {
  const vis = (el) => !!el && el.offsetParent !== null;
  const drawer = [...document.querySelectorAll('.download-center-drawer')].find(vis);
  if (!drawer) return { open: false, loading: false, rows: [] };
  const norm = (t) => String(t || '').replace(/\s+/g, ' ').trim().normalize('NFC');
  const TIME = /\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}/;
  // Bảng có hai bản: bản chính có chữ ngày, bản cố định bên phải có nút. Gộp theo giờ đề xuất.
  const byTime = new Map();
  for (const tr of drawer.querySelectorAll('tr.ccmvn-table__row, tbody tr')) {
    const text = norm(tr.textContent);
    const t = TIME.exec(text);
    if (!t) continue;
    const cur = byTime.get(t[0]) || { time: t[0], name: '', status: '', canDownload: false };
    const tds = [...tr.querySelectorAll('td')];
    const name = norm(tds[1]?.textContent);
    if (name && !TIME.test(name) && !cur.name) cur.name = name;
    const tag = tr.querySelector('.download-center__status, .el-tag');
    if (tag && !cur.status) {
      if (/el-tag--danger/.test(tag.className) || /lỗi|thất bại/i.test(tag.textContent)) cur.status = 'failed';
      else if (/el-tag--success/.test(tag.className) || /hoàn thành/i.test(tag.textContent)) cur.status = 'done';
      else cur.status = 'pending';
    }
    if (tr.querySelector('.el-icon-loading') && !cur.status) cur.status = 'pending';
    if ([...tr.querySelectorAll('button')].some((b) => !/download-center__delete/.test(b.className) && norm(b.textContent) === 'Tải về')) cur.canDownload = true;
    byTime.set(t[0], cur);
  }
  const rows = [...byTime.values()].map((r) => ({ ...r, status: r.status || 'pending' }));
  const loading = [...drawer.querySelectorAll('.el-loading-mask')].some((m) => m.style.display !== 'none' && m.offsetParent !== null);
  return { open: true, loading, rows };
}

/** Mở ngăn Trung tâm tải xuống nếu chưa mở (bấm nút "Trung tâm tải xuống"), chờ tối đa vài giây. */
export async function jtOpenDownloadCenter() {
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const isOpen = () => [...document.querySelectorAll('.download-center-drawer')].some((d) => d.offsetParent !== null);
  if (!isOpen()) {
    const norm = (t) => String(t || '').replace(/\s+/g, ' ').trim().normalize('NFC');
    const btn = document.querySelector('button.download-center__button')
      || [...document.querySelectorAll('button')].find((b) => norm(b.textContent) === 'Trung tâm tải xuống');
    if (!btn) return { ok: false, reason: 'Không thấy nút "Trung tâm tải xuống" (giao diện J&T có thể đã đổi).' };
    btn.click();
  }
  for (let i = 0; i < 20 && !isOpen(); i++) await wait(250);
  if (!isOpen()) return { ok: false, reason: 'Ngăn "Trung tâm tải xuống" không mở ra.' };
  await wait(600);
  return { ok: true };
}

/** Bấm "Làm mới" trong ngăn (trang cũng tự làm mới 5 giây một lần khi còn dòng đang xử lý). */
export function jtRefreshDownloads() {
  const drawer = [...document.querySelectorAll('.download-center-drawer')].find((d) => d.offsetParent !== null);
  const btn = drawer && [...drawer.querySelectorAll('button')].find((b) => /^\s*Làm mới\s*$/.test(b.textContent));
  if (!btn) return false;
  btn.click();
  return true;
}

/** Đóng ngăn để không che các nút của trang đơn hàng. */
export function jtCloseDownloadCenter() {
  const drawer = [...document.querySelectorAll('.download-center-drawer')].find((d) => d.offsetParent !== null);
  const btn = drawer && drawer.querySelector('.el-drawer__close-btn');
  if (!btn) return false;
  btn.click();
  return true;
}

/** Bấm "Tải về" của dòng có giờ đề xuất `time`. Không bao giờ bấm "Xóa". */
export function jtDownloadCenterDownload(time) {
  const drawer = [...document.querySelectorAll('.download-center-drawer')].find((d) => d.offsetParent !== null);
  if (!drawer) return false;
  const norm = (t) => String(t || '').replace(/\s+/g, ' ').trim().normalize('NFC');
  for (const tr of drawer.querySelectorAll('tr.ccmvn-table__row, tbody tr')) {
    const btn = [...tr.querySelectorAll('button')].find((b) => !/download-center__delete/.test(b.className) && norm(b.textContent) === 'Tải về');
    if (btn && norm(tr.textContent).includes(time)) { btn.click(); return true; }
  }
  // Bản bảng có nút (cố định bên phải) có thể không chứa chữ ngày: bấm nút cùng vị trí dòng với bản có ngày.
  const all = [...drawer.querySelectorAll('tr.ccmvn-table__row, tbody tr')];
  const withTime = all.filter((tr) => norm(tr.textContent).includes(time) && tr.closest('.ccmvn-table__body-wrapper, .ccmvn-table__body'));
  for (const tr of withTime) {
    const idx = [...tr.parentElement.children].indexOf(tr);
    const fixed = drawer.querySelector('.ccmvn-table__fixed-right tbody');
    const tr2 = fixed && fixed.children[idx];
    const btn = tr2 && [...tr2.querySelectorAll('button')].find((b) => !/download-center__delete/.test(b.className) && norm(b.textContent) === 'Tải về');
    if (btn) { btn.click(); return true; }
  }
  return false;
}

// ---------- Trang "Dòng tiền" > "Lịch sử đối soát" (mỗi kỳ có nút Tải về) ----------
// Extension chỉ: đọc danh sách kỳ, chọn khoảng "Chu kỳ đối soát" (như người bấm lịch), bấm Tra cứu và bấm nút Tải về của từng kỳ.
// Không đăng nhập, không rút tiền, không sửa gì trên J&T.

/** Trạng thái trang Dòng tiền: đã đăng nhập chưa, có bảng kỳ đối soát chưa, đang tải không, các kỳ đang hiện. */
export function jtCashState() {
  const visible = (el) => !!(el && el.offsetParent !== null);
  const rows = [...document.querySelectorAll('.el-table__body tr, table tbody tr')].filter((r) => r.querySelector('.cycle-btn'));
  const codes = [...new Set(rows.map((r) => r.querySelector('.cycle-btn').innerText.trim()))];
  const input = document.querySelector('input[placeholder="Chu kỳ đối soát"]');
  const next = document.querySelector('.el-pagination .btn-next');
  return {
    url: location.href,
    loginPage: location.pathname.startsWith('/login'),
    hasTable: !!input,
    loading: [...document.querySelectorAll('.el-loading-mask')].some(visible),
    range: input ? input.value : '',
    codes,
    hasNext: !!next && !next.disabled && !/disabled/.test(next.className),
  };
}

/**
 * Chọn khoảng "Chu kỳ đối soát" bằng lịch của J&T (J&T không cho gõ tay và chỉ cho tối đa khoảng 31 ngày),
 * rồi bấm Tra cứu. a = [năm, tháng, ngày] ngày đầu, b = [năm, tháng, ngày] ngày cuối.
 * -> { ok, value, reason }
 */
export async function jtPickPeriodRange(a, b) {
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const input = document.querySelector('input[placeholder="Chu kỳ đối soát"]');
  if (!input) return { ok: false, reason: 'Không thấy ô "Chu kỳ đối soát" (giao diện J&T có thể đã đổi).' };
  const panel = () => [...document.querySelectorAll('.el-date-range-picker')].find((p) => p.offsetParent !== null);
  // Lịch của J&T mở khi ô nhận focus. Tab J&T đang ở nền thì focus() không bắn sự kiện, nên thử lần lượt: bấm, focus thật, focus giả.
  if (!panel()) { input.click(); await wait(500); }
  if (!panel()) { input.focus(); await wait(500); }
  if (!panel()) { input.dispatchEvent(new FocusEvent('focus')); input.dispatchEvent(new MouseEvent('click', { bubbles: true })); await wait(600); }
  if (!panel()) return { ok: false, reason: 'Lịch chọn chu kỳ không mở ra.' };
  const ym = (h) => {
    const m = /Tháng\s+(\d+)\s+Năm\s+(\d+)/.exec(h ? h.innerText : '');
    return m ? Number(m[2]) * 12 + Number(m[1]) - 1 : null;
  };
  const left = () => ym(panel().querySelectorAll('.el-date-range-picker__header')[0]);
  const goLeft = async (target) => {
    for (let i = 0; i < 60 && left() !== target; i++) {
      const arrow = panel().querySelector(left() > target ? '.el-icon-arrow-left' : '.el-icon-arrow-right');
      if (!arrow) return false;
      arrow.click();
      await wait(150);
    }
    return left() === target;
  };
  const pickDay = async (d) => {
    const cell = [...panel().querySelectorAll('.el-date-range-picker__content')[0].querySelectorAll('td')]
      .find((t) => !/disabled|prev-month|next-month/.test(t.className) && t.innerText.trim() === String(d));
    if (!cell) return false;
    (cell.querySelector('span') || cell).click();
    await wait(300);
    return true;
  };
  if (!(await goLeft(a[0] * 12 + a[1] - 1)) || !(await pickDay(a[2]))) return { ok: false, reason: 'Không chọn được ngày bắt đầu trên lịch J&T.' };
  if (!panel()) return { ok: false, reason: 'Lịch J&T đóng bất ngờ sau khi chọn ngày bắt đầu.' };
  if (!(await goLeft(b[0] * 12 + b[1] - 1)) || !(await pickDay(b[2]))) return { ok: false, reason: 'Không chọn được ngày kết thúc trên lịch J&T (có thể vượt số ngày J&T cho phép).' };
  await wait(400);
  const p2 = (n) => String(n).padStart(2, '0');
  const expect = `${p2(a[2])}-${p2(a[1])}-${a[0]} --- ${p2(b[2])}-${p2(b[1])}-${b[0]}`;
  if (input.value !== expect) return { ok: false, value: input.value, reason: `Lịch J&T hiện "${input.value}", không phải "${expect}".` };
  const search = [...document.querySelectorAll('button')].find((x) => /Tra cứu/.test(x.innerText));
  if (!search) return { ok: false, reason: 'Không thấy nút Tra cứu.' };
  search.click();
  return { ok: true, value: input.value };
}

/** Bấm "Trang sau" của bảng kỳ đối soát; false nếu hết trang. */
export function jtPeriodNextPage() {
  const next = document.querySelector('.el-pagination .btn-next');
  if (!next || next.disabled || /disabled/.test(next.className)) return false;
  next.click();
  return true;
}

/** Bấm nút Tải về (biểu tượng tải) của đúng kỳ có mã `code`. false nếu không thấy kỳ đó. */
export function jtPeriodDownload(code) {
  const row = [...document.querySelectorAll('.el-table__body tr, table tbody tr')]
    .find((r) => (r.querySelector('.cycle-btn')?.innerText || '').trim() === code);
  if (!row) return false;
  const buttons = [...row.querySelectorAll('button')];
  const btn = buttons.find((x) => /icon-download/.test(x.querySelector('use')?.getAttribute('xlink:href') || x.querySelector('use')?.getAttribute('href') || '')) || buttons[0];
  if (!btn) return false;
  btn.click();
  return true;
}
