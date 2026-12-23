// Làm việc với adh bằng chính các trang HTML hiện có (không cần sửa backend).
// Phiên đăng nhập là cookie của trình duyệt; mật khẩu chỉ đi qua form đăng nhập và KHÔNG được lưu.
import { datesIn, parseSettlementLatestEnd } from './util.js';

const text = (el) => (el?.textContent ?? '').replace(/\s+/g, ' ').trim();

export class AdhError extends Error {}

export class AdhClient {
  constructor(baseUrl) {
    this.base = baseUrl.replace(/\/+$/, '');
    this.origin = new URL(this.base).origin;
  }

  async #fetch(path, init = {}) {
    const url = path.startsWith('http') ? path : this.base + path;
    const r = await fetch(url, { credentials: 'include', redirect: 'follow', ...init });
    const html = await r.text();
    return { url: r.url, status: r.status, doc: new DOMParser().parseFromString(html, 'text/html') };
  }

  #isLogin(url) { return new URL(url).pathname.startsWith('/login'); }

  /** Địa chỉ gửi form: chỉ chấp nhận đúng máy chủ adh, tránh bị chuyển hướng gửi dữ liệu đi nơi khác. */
  #resolve(form, pageUrl) {
    const u = new URL(form.getAttribute('action') || pageUrl, pageUrl);
    if (u.origin !== this.origin) throw new AdhError('Form trả về địa chỉ lạ, dừng để an toàn.');
    return u.toString();
  }

  /** Gom các ô của form (ô ẩn, ô chọn, ô chữ) thành dữ liệu gửi đi. */
  static formBody(form, overrides = {}) {
    const body = new URLSearchParams();
    for (const el of form.querySelectorAll('input[name], select[name]')) {
      if (el.disabled) continue;
      if (el.tagName === 'INPUT' && ['file', 'submit', 'button', 'checkbox', 'radio'].includes(el.type)) continue;
      body.append(el.getAttribute('name'), el.value ?? '');
    }
    for (const [k, v] of Object.entries(overrides)) body.set(k, v);
    return body;
  }

  async #postForm(form, pageUrl, overrides) {
    return this.#fetch(this.#resolve(form, pageUrl), {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: AdhClient.formBody(form, overrides),
    });
  }

  /** Đã đăng nhập chưa (phiên trong trình duyệt còn hiệu lực)? */
  async isLoggedIn() {
    const p = await this.#fetch('/imports/new');
    return !this.#isLogin(p.url) && p.status < 400;
  }

  async login(username, password) {
    const page = await this.#fetch('/login');
    const form = page.doc.querySelector('form[method="post" i]');
    if (!form) {
      if (!this.#isLogin(page.url)) return; // đã đăng nhập sẵn
      throw new AdhError('Không thấy form đăng nhập của adh; kiểm tra lại địa chỉ.');
    }
    const res = await this.#postForm(form, page.url, { username, password });
    const u = new URL(res.url);
    if (u.pathname.startsWith('/login')) {
      if (u.searchParams.has('locked')) throw new AdhError('Bạn đã nhập sai nhiều lần, vui lòng đợi 15 phút rồi thử lại.');
      throw new AdhError('Sai tên đăng nhập hoặc mật khẩu.');
    }
  }

  async logout() {
    const p = await this.#fetch('/imports/new');
    const form = p.doc.querySelector('form[action$="/logout"]');
    if (form) await this.#postForm(form, p.url);
  }

  // ---------- Đơn hàng ----------

  /** Đọc mục "Cần xuất Excel từ ngày nào?" của J&T. -> { hasData, ranges: [{from, to}] } */
  async jtAdvice() {
    const p = await this.#fetch('/imports/new');
    if (this.#isLogin(p.url)) throw new AdhError('Phiên adh đã hết, hãy đăng nhập lại.');
    const panel = [...p.doc.querySelectorAll('.panel')].find((el) => /J&T/.test(text(el.querySelector('h3'))));
    if (!panel) throw new AdhError('Không đọc được mục J&T trên trang Nhập file của adh.');
    const body = text(panel);
    if (/Chưa nhập đơn nào/.test(body)) return { hasData: false, ranges: [] };
    const items = [...panel.querySelectorAll('ol li')].map(text);
    const sources = items.length ? items : [(/Xuất từ ngày[\s\S]*?\(hôm nay\)/.exec(body) ?? [''])[0]];
    const ranges = [];
    for (const s of sources) {
      const d = datesIn(s);
      if (d.length >= 2) ranges.push({ from: d[0], to: d[1] });
    }
    if (!ranges.length) throw new AdhError('Không đọc được khoảng ngày từ trang Nhập file của adh.');
    return { hasData: true, ranges };
  }

  /** Tải các file J&T lên, đi qua bước chọn cột (adh đã đoán sẵn) đến trang xem trước. Chưa lưu gì. */
  async uploadOrders(files) {
    const page = await this.#fetch('/imports/new');
    const form = page.doc.querySelector('form[enctype="multipart/form-data"]');
    if (!form) throw new AdhError('Không thấy form tải file của adh.');
    const fd = new FormData();
    fd.append('carrier', 'JT_EXPRESS');
    for (const f of files) fd.append('file', new Blob([f.bytes]), f.name);
    const up = await this.#fetch(this.#resolve(form, page.url), { method: 'POST', body: fd });
    const mapping = /\/imports\/(\d+)\/mapping/.exec(up.url);
    if (!mapping) throw new AdhError(this.#failure(up, 'adh không nhận file'));
    const mapForm = up.doc.querySelector('#mapform');
    if (!mapForm) throw new AdhError(this.#failure(up, 'Không thấy bước chọn cột'));
    const missing = [...up.doc.querySelectorAll('.maprow')]
      .filter((row) => row.querySelector('.badge') && !row.querySelector('select')?.value);
    if (missing.length) {
      throw new AdhError(`adh chưa đoán được hết cột bắt buộc. Hãy mở ${up.url} để chọn cột bằng tay.`);
    }
    const wrong = wrongTrackingColumn(up.doc);
    if (wrong) throw new AdhError(`adh đoán cột "Mã vận đơn" là "${wrong}", sai (đó là cột trạng thái). Dừng để không tạo đơn sai. Hãy mở ${up.url} chọn lại cột Mã vận đơn.`);
    const prev = await this.#postForm(mapForm, up.url);
    return { batchId: Number(mapping[1]), ...this.#readPreview(prev, '.cards.c5') };
  }

  /** Bấm "Xác nhận nhập" ở trang xem trước đơn hàng. */
  async commitOrders(preview) {
    const res = await this.#postForm(preview.commitForm, preview.url);
    if (!/\/imports\/\d+$/.test(new URL(res.url).pathname)) throw new AdhError(this.#failure(res, 'Nhập không thành công'));
    return { url: res.url, cards: this.#cards(res.doc) };
  }

  // ---------- Đối soát ----------

  async settlementAdvice() {
    const p = await this.#fetch('/imports/settlement');
    if (this.#isLogin(p.url)) throw new AdhError('Phiên adh đã hết, hãy đăng nhập lại.');
    // codes: các mã kỳ adh đã có (cột "Kỳ" của bảng "Các kỳ đã nhập"), để extension khỏi tải lại.
    const codes = [...p.doc.querySelectorAll('td.mono')].map(text).filter(Boolean);
    return { latestEnd: parseSettlementLatestEnd(text(p.doc.querySelector('main'))), codes };
  }

  async uploadSettlement(files) {
    const page = await this.#fetch('/imports/settlement');
    const form = page.doc.querySelector('form[enctype="multipart/form-data"]');
    if (!form) throw new AdhError('Không thấy form tải file đối soát của adh.');
    const fd = new FormData();
    for (const f of files) fd.append('file', new Blob([f.bytes]), f.name);
    const up = await this.#fetch(this.#resolve(form, page.url), { method: 'POST', body: fd });
    if (!/\/imports\/settlement\/\d+$/.test(new URL(up.url).pathname)) throw new AdhError(this.#failure(up, 'adh không nhận file đối soát'));
    const preview = this.#readPreview(up, '.cards.c5');
    // Số đơn sẽ được đổi thành "Giao thành công" nhờ đối soát = số khách có thể hết cờ "Cần kiểm tra".
    preview.upgraded = Number((/([\d.,]+)\s*đơn sẽ được đổi thành Giao thành công/.exec(text(up.doc.querySelector('main'))) ?? [])[1]?.replace(/[.,]/g, '') ?? 0);
    return preview;
  }

  async commitSettlement(preview) {
    const res = await this.#postForm(preview.commitForm, preview.url);
    if (new URL(res.url).pathname !== '/imports/settlement') throw new AdhError(this.#failure(res, 'Nhập đối soát không thành công'));
    return text(res.doc.querySelector('.notice.ok'));
  }

  // ---------- Đọc trang ----------

  #cards(doc, sel = '.cards .card') {
    return [...doc.querySelectorAll(sel)].map((c) => ({
      label: text(c.querySelector('.label')), value: Number(text(c.querySelector('.big')).replace(/[.,]/g, '')),
    }));
  }

  #readPreview(res, cardsSel) {
    const commitForm = res.doc.querySelector('form[action*="/commit"]');
    const cards = this.#cards(res.doc, `${cardsSel} .card`);
    if (!commitForm || !cards.length) throw new AdhError(this.#failure(res, 'Không đọc được trang xem trước'));
    return {
      url: res.url,
      cards,
      notices: [...res.doc.querySelectorAll('.notice')].map(text),
      canCommit: !commitForm.querySelector('button[type=submit]')?.disabled,
      commitForm,
    };
  }

  #failure(res, fallback) {
    const msg = text(res.doc.querySelector('.notice.bad')) || text(res.doc.querySelector('main h1')) || '';
    return msg ? `${fallback}: ${msg}` : `${fallback} (mã ${res.status}).`;
  }
}

/**
 * Cột adh đã chọn cho "Mã vận đơn" nếu đó là cột trạng thái (hoặc trùng cột trạng thái), ngược lại chuỗi rỗng.
 * 18-23/12/2026 adh nhớ nhầm "Mã vận đơn" = "Trạng thái vận đơn" nên mọi đơn gộp thành vài đơn mang tên trạng thái.
 */
export function wrongTrackingColumn(doc) {
  const pick = (startsWith) => {
    const row = [...doc.querySelectorAll('.maprow')]
      .find((r) => (r.querySelector('label')?.textContent ?? '').replace(/\s+/g, ' ').trim().normalize('NFC').startsWith(startsWith));
    const sel = row?.querySelector('select');
    return sel ? [...sel.querySelectorAll('option')].find((o) => o.hasAttribute('selected'))?.getAttribute('value') ?? sel.value ?? '' : '';
  };
  const tracking = pick('Mã vận đơn');
  if (!tracking) return '';
  const status = pick('Trạng thái đơn');
  const bad = /trạng thái|status/i.test(tracking.normalize('NFC')) || (status && status === tracking);
  return bad ? tracking : '';
}
