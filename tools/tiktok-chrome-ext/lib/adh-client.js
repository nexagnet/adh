// Làm việc với adh bằng chính các trang HTML hiện có (không cần sửa backend): /login và /imports/tiktok.
// Phiên đăng nhập là cookie của trình duyệt; mật khẩu chỉ đi qua form đăng nhập.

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
    const p = await this.#fetch('/imports/tiktok');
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
    const p = await this.#fetch('/imports/tiktok');
    const form = p.doc.querySelector('form[action$="/logout"]');
    if (form) await this.#postForm(form, p.url);
  }

  /** Các lần nhập TikTok gần đây trên adh: [{ filename, at, rows }] (mới nhất trước). */
  async recent() {
    const p = await this.#fetch('/imports/tiktok');
    if (this.#isLogin(p.url)) throw new AdhError('Phiên adh đã hết, hãy đăng nhập lại.');
    const section = [...p.doc.querySelectorAll('section')].find((s) => /Đã nhập/.test(s.getAttribute('data-sub') || ''));
    const rows = [...(section ?? p.doc).querySelectorAll('table tr')].slice(1)
      .map((tr) => [...tr.querySelectorAll('td')].map(text)).filter((c) => c.length === 3 && !/^Chưa nhập/.test(c[0]));
    return rows.map(([filename, at, n]) => ({ filename, at, rows: Number(n.replace(/[.,]/g, '')) || 0 }));
  }

  /** Tải file CSV đã bỏ cột người mua lên adh, đi qua bước chọn cột (adh đã đoán sẵn) đến trang xem trước. Chưa lưu gì. */
  async uploadTikTok(name, csvText) {
    const page = await this.#fetch('/imports/tiktok');
    if (this.#isLogin(page.url)) throw new AdhError('Phiên adh đã hết, hãy đăng nhập lại.');
    const form = page.doc.querySelector('form[enctype="multipart/form-data"]');
    if (!form) throw new AdhError('Không thấy form tải file đơn TikTok của adh.');
    const fd = new FormData();
    fd.append('file', new Blob([csvText], { type: 'text/csv' }), name);
    const up = await this.#fetch(this.#resolve(form, page.url), { method: 'POST', body: fd });
    if (!/\/imports\/tiktok\/\d+\/mapping/.test(new URL(up.url).pathname)) throw new AdhError(this.#failure(up, 'adh không nhận file'));
    const mapForm = up.doc.querySelector('form[action*="/preview"]');
    if (!mapForm) throw new AdhError(this.#failure(up, 'Không thấy bước chọn cột'));
    const chosen = (name) => mapForm.querySelector(`select[name="${name}"]`)?.value;
    for (const need of ['col_TRACKING_NO', 'col_PRODUCT_NAME']) {
      // Cột sản phẩm có thể thiếu nếu file chỉ có SKU; adh chấp nhận SKU thay tên sản phẩm.
      if (need === 'col_PRODUCT_NAME' && chosen('col_SKU')) continue;
      if (!chosen(need)) throw new AdhError(`adh chưa đoán được cột bắt buộc (${need}). Hãy mở ${up.url} để chọn cột bằng tay.`);
    }
    const prev = await this.#postForm(mapForm, up.url);
    return this.#readPreview(prev);
  }

  /** Bấm "Xác nhận nhập" ở trang xem trước. adh chuyển sang trang Nhóm hàng khi xong. */
  async commitTikTok(preview) {
    const res = await this.#postForm(preview.commitForm, preview.url);
    if (new URL(res.url).pathname !== '/product-groups') throw new AdhError(this.#failure(res, 'Nhập không thành công'));
    return { url: res.url, message: text(res.doc.querySelector('.notice.ok')) };
  }

  #readPreview(res) {
    const commitForm = res.doc.querySelector('form[action*="/commit"]');
    const cards = [...res.doc.querySelectorAll('.cards .card')].map((c) => ({
      label: text(c.querySelector('.label')), value: Number(text(c.querySelector('.big')).replace(/[.,]/g, '')),
    }));
    if (!cards.length) throw new AdhError(this.#failure(res, 'Không đọc được trang xem trước'));
    return {
      url: res.url,
      cards,
      notices: [...res.doc.querySelectorAll('.notice')].map((n) => ({ text: text(n), bad: n.classList.contains('bad') })),
      canCommit: !!commitForm,
      commitForm,
    };
  }

  #failure(res, fallback) {
    const msg = text(res.doc.querySelector('.notice.bad')) || text(res.doc.querySelector('main h1')) || '';
    return msg ? `${fallback}: ${msg}` : `${fallback} (mã ${res.status}).`;
  }
}
