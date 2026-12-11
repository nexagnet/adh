// Test các hàm chạy trong tab TikTok Seller Center, trên DOM giả (linkedom). Không nối TikTok thật.
import test from 'node:test';
import assert from 'node:assert/strict';
import { parseHTML } from 'linkedom';
import { sellerState, sellerClick, sellerInstall, sellerDrain, sellerExportScope } from '../lib/seller-page.js';

function load(html, path = '/order') {
  const { document, window } = parseHTML(`<!DOCTYPE html><html><body>${html}</body></html>`);
  // linkedom không có bố cục: coi mọi phần tử là hiện, trừ phần tử có hidden hoặc style display:none.
  const hidden = (el) => { for (let n = el; n; n = n.parentElement) if (n.hasAttribute?.('hidden')) return true; return false; };
  for (const el of document.querySelectorAll('*')) {
    el.getBoundingClientRect = () => (hidden(el) ? { width: 0, height: 0 } : { width: 100, height: 30 });
    Object.defineProperty(el, 'innerText', { get: () => el.textContent });
  }
  globalThis.document = document;
  globalThis.location = { origin: 'https://seller-vn.tiktok.com', pathname: path, href: `https://seller-vn.tiktok.com${path}` };
  globalThis.getComputedStyle = () => ({ visibility: 'visible', display: 'block', opacity: '1' });
  const clicked = [];
  for (const b of document.querySelectorAll('button, a, [role="button"], [role="tab"]')) b.click = () => clicked.push(b.textContent.trim());
  return { document, window, clicked };
}

test('trang đơn hàng có nút Xuất: nhận là orders, chỉ liệt kê chữ ngắn trên nút', () => {
  load('<button>Xuất</button><button>Tải mẫu</button><table><tr><td>Nguyễn Văn Giả 0900000001</td></tr></table>');
  const s = sellerState();
  assert.equal(s.kind, 'orders');
  assert.equal(s.hasExport, true);
  assert.deepEqual(s.buttons, ['Xuất', 'Tải mẫu']);
  assert.ok(!JSON.stringify(s).includes('Nguyễn Văn Giả'), 'không trả nội dung bảng đơn');
});

test('nhận ra trang đăng nhập (ô mật khẩu hoặc đường dẫn) và captcha', () => {
  load('<input type="password"><button>Đăng nhập</button>', '/account/login');
  assert.equal(sellerState().kind, 'login');
  load('<div class="arco-modal" role="dialog">Kéo mảnh ghép vào đúng vị trí</div><button>Xuất</button>');
  assert.equal(sellerState().kind, 'captcha');
  load('<div id="captcha_container"><canvas></canvas></div>', '/order');
  assert.equal(sellerState().kind, 'captcha');
});

test('hộp thoại hỏi mã xác minh thì dừng chờ người', () => {
  load('<div role="dialog">Nhập mã xác minh đã gửi tới số của bạn</div>');
  assert.equal(sellerState().kind, 'verify');
});

test('captcha ẩn (widget có sẵn nhưng không hiện) không tính', () => {
  load('<div id="captcha_container" hidden></div><button>Xuất</button>');
  assert.equal(sellerState().kind, 'orders');
});

test('bấm nút Xuất ngoài hộp thoại, không bấm "Xuất lịch sử" hay nút tương tự', () => {
  const { clicked } = load('<button>Xuất lịch sử</button><button>Xuất</button>');
  assert.deepEqual(sellerClick('open-export'), { ok: true, label: 'Xuất' });
  assert.deepEqual(clicked, ['Xuất']);
});

test('không thấy nút Xuất thì báo các nút đang có và không bấm gì', () => {
  const { clicked } = load('<button>Lọc</button><button>Tải mẫu</button>');
  const r = sellerClick('open-export');
  assert.equal(r.ok, false);
  assert.deepEqual(r.labels, ['Lọc', 'Tải mẫu']);
  assert.equal(clicked.length, 0);
});

test('xác nhận xuất chỉ bấm trong hộp thoại; không có hộp thoại thì không bấm gì', () => {
  let ctx = load('<button>Xuất</button>');
  assert.equal(sellerClick('confirm-export').ok, false);
  assert.equal(ctx.clicked.length, 0);
  ctx = load('<button>Xuất</button><div role="dialog"><button>Hủy</button><button class="btn-primary">Xuất</button></div>');
  assert.deepEqual(sellerClick('confirm-export'), { ok: true, label: 'Xuất' });
  assert.equal(ctx.clicked.length, 1);
});

test('"Tải xuống" ngoài hộp thoại (ví dụ tải ứng dụng) không bao giờ bị bấm', () => {
  const ctx = load('<a href="/app">Tải xuống</a><button>Xuất</button>');
  assert.equal(sellerClick('download', Date.now()).ok, false);
  assert.equal(ctx.clicked.length, 0);
});

const rows = `<div role="dialog">
  <div class="row"><span>Chờ vận chuyển đơn hàng-2026-12-09-10:18.csv</span><button>Tải xuống</button></div>
  <div class="row"><span>Chờ vận chuyển đơn hàng-2026-12-08-09:00.csv</span><button>Tải xuống</button></div>
</div>`;
const T = (h, m) => new Date(2026, 11, 11, h, m).getTime();

test('lịch xuất chỉ có file cũ: KHÔNG bấm Tải xuống (đúng lỗi ngày 11/12: từng bấm file cũ nhất)', () => {
  const ctx = load(rows);
  const r = sellerClick('download', T(14, 21), T(14, 22));
  assert.equal(r.ok, false);
  assert.match(r.reason, /vừa xuất/);
  assert.equal(ctx.clicked.length, 0);
});

test('có dòng file vừa xuất thì chỉ bấm đúng dòng đó, không bấm file cũ', () => {
  const ctx = load(rows.replace('</div>\n</div>', '</div>\n  <div class="row"><span>Tất cả đơn hàng-2026-12-11-14:22.csv</span><button>Tải xuống</button></div>\n</div>'));
  // Bố cục thử: dòng mới ở cuối danh sách (đúng chỗ extension từng bấm nhầm file cũ).
  const r = sellerClick('download', T(14, 21), T(14, 23));
  assert.deepEqual(r, { ok: true, label: 'Tải xuống' });
  assert.equal(ctx.clicked.length, 1);
  assert.ok(ctx.document.querySelectorAll('.row')[2].querySelector('button').textContent === 'Tải xuống');
});

test('không leo lên cả danh sách để đoán: dòng chứa nhiều giờ thì bỏ', () => {
  const ctx = load('<div role="dialog"><button>Tải xuống</button><p>a-2026-12-11-14:22.csv b-2026-12-11-14:23.csv</p></div>');
  assert.equal(sellerClick('download', T(14, 21), T(14, 25)).ok, false);
  assert.equal(ctx.clicked.length, 0);
});

test('chọn thẻ "Tất cả" (kể cả khi có số đếm) nhưng không bấm "Tất cả" của thứ khác', () => {
  let ctx = load('<div role="tab">Chờ vận chuyển (0)</div><div role="tab">Tất cả 3.914</div><button>Tất cả cửa hàng</button>');
  assert.equal(sellerClick('select-all-tab').ok, true);
  assert.deepEqual(ctx.clicked, ['Tất cả 3.914']);
});

test('phạm vi xuất: chỉ lựa chọn ĐANG CHỌN quyết định 0 đơn (dòng "chờ vận chuyển (0 đơn hàng)" không được chặn)', () => {
  const dlg = (c1, c2) => `<div role="dialog"><label class="arco-radio ${c1}"><input type="radio" ${c1 ? 'checked' : ''}><span>Đơn hàng đã lọc (3878 đơn hàng)</span></label>`
    + `<label class="arco-radio ${c2}"><input type="radio" ${c2 ? 'checked' : ''}><span>Tất cả đơn hàng đang chờ vận chuyển (0 đơn hàng)</span></label>`
    + '<label class="arco-radio"><input type="radio"><span>Tất cả đơn hàng trong tab hiện tại</span></label>'
    + '<div>Lịch sử xuất: Chờ vận chuyển đơn hàng-2026-12-09-10:18.csv</div></div>';
  load(dlg('arco-radio-checked', ''));
  const ok = sellerExportScope();
  assert.equal(ok.zero, false);
  assert.deepEqual(ok.selected, ['Đơn hàng đã lọc (3878 đơn hàng)']);
  load(dlg('', 'arco-radio-checked'));
  assert.equal(sellerExportScope().zero, true);
});

test('phạm vi xuất: không đọc được lựa chọn nào đang chọn thì chỉ dừng khi MỌI lựa chọn đều 0', () => {
  load('<div role="dialog"><div>Đơn hàng đã lọc (3878 đơn hàng)</div><div>Tất cả đơn hàng đang chờ vận chuyển (0 đơn hàng)</div></div>');
  const a = sellerExportScope();
  assert.equal(a.zero, false);
  assert.equal(a.selected.length, 0);
  load('<div role="dialog"><div>Đơn hàng đã lọc (0 đơn hàng)</div><div>Tất cả đơn hàng đang chờ vận chuyển (0 đơn hàng)</div></div>');
  assert.equal(sellerExportScope().zero, true);
  load('<div role="dialog">Xuất đơn hàng, chọn định dạng CSV</div>');
  assert.equal(sellerExportScope().zero, false);
});

test('việc lạ bị từ chối', () => {
  load('<button>Hủy đơn</button>');
  assert.equal(sellerClick('cancel-order').ok, false);
});

test('bộ bắt file: link tải một lần chỉ được tải ĐÚNG MỘT lần, trong tab, và không để trình duyệt tự tải', async () => {
  // Môi trường trình duyệt giả tối thiểu: sellerInstall vá URL.createObjectURL, HTMLAnchorElement.click và EventTarget.dispatchEvent.
  const natives = [];
  class FakeEventTarget { dispatchEvent() { return true; } }
  class FakeAnchor extends FakeEventTarget {
    constructor(attrs) { super(); this.attrs = attrs; this.href = ''; this.download = attrs.download ?? ''; }
    hasAttribute(n) { return n in this.attrs; }
    click() { natives.push(this.href); }
  }
  const saved = { window: globalThis.window, URL: globalThis.URL, A: globalThis.HTMLAnchorElement, E: globalThis.EventTarget, fetch: globalThis.fetch };
  const fetched = [];
  globalThis.window = {};
  globalThis.EventTarget = FakeEventTarget;
  globalThis.HTMLAnchorElement = FakeAnchor;
  globalThis.URL = { createObjectURL: (b) => `blob:test/${b.size}` };
  globalThis.fetch = async (url) => {
    fetched.push(url);
    if (fetched.filter((u) => u === url).length > 1) return { ok: false, status: 400, headers: { get: () => '' } };
    return { ok: true, status: 200, headers: { get: (h) => (h === 'content-disposition' ? 'attachment; filename="don.csv"' : '') }, blob: async () => new Blob(['Tracking ID,Product Name\nJT1,Áo']) };
  };
  globalThis.FileReader = class {
    readAsDataURL(blob) { blob.arrayBuffer().then((ab) => { this.result = `data:;base64,${Buffer.from(ab).toString('base64')}`; this.onload(); }); }
  };
  try {
    assert.equal(sellerInstall(), true);
    assert.equal(sellerInstall(), true, 'cài hai lần không vá chồng');
    const link = 'https://seller-vn.tiktok.com/easesafe/oec_trade_order_export/object/x?use-disposable=1';
    const a = new FakeAnchor({ download: '' });
    a.href = link;
    a.click(); a.click(); // trang bấm hai lần: vẫn chỉ tải một lần
    const d = new FakeAnchor({ download: '' }); d.href = link; d.dispatchEvent({ type: 'click' });
    await new Promise((r) => setTimeout(r, 20));
    assert.deepEqual(fetched, [link], 'link một lần chỉ được dùng một lần');
    assert.deepEqual(natives, [], 'không để trình duyệt tự tải (file có dữ liệu người mua không rơi xuống ổ đĩa)');
    const blobA = new FakeAnchor({ download: 'b.csv' });
    blobA.href = URL.createObjectURL(new Blob(['x,y']));
    blobA.click();
    const plain = new FakeAnchor({});
    plain.href = 'https://seller-vn.tiktok.com/help';
    plain.click();
    assert.deepEqual(natives, ['https://seller-vn.tiktok.com/help'], 'liên kết thường vẫn chạy bình thường');
    const got = await sellerDrain();
    assert.equal(got.files.length, 2);
    assert.equal(got.files[0].name, 'don.csv');
    assert.equal(Buffer.from(got.files[0].b64, 'base64').toString('utf8'), 'Tracking ID,Product Name\nJT1,Áo');
    assert.deepEqual(got.errors, []);
    assert.equal(got.pending, 0);
    const again = await sellerDrain();
    assert.equal(again.files.length, 0);
  } finally {
    delete globalThis.FileReader;
    Object.assign(globalThis, { window: saved.window, URL: saved.URL, HTMLAnchorElement: saved.A, EventTarget: saved.E, fetch: saved.fetch });
  }
});

test('bộ bắt file: tải lỗi thì báo lỗi ngắn, không tải lại', async () => {
  class FakeEventTarget { dispatchEvent() { return true; } }
  class FakeAnchor extends FakeEventTarget { constructor() { super(); this.href = ''; } hasAttribute() { return true; } click() {} }
  const saved = { window: globalThis.window, URL: globalThis.URL, A: globalThis.HTMLAnchorElement, E: globalThis.EventTarget, fetch: globalThis.fetch };
  let calls = 0;
  globalThis.window = {}; globalThis.EventTarget = FakeEventTarget; globalThis.HTMLAnchorElement = FakeAnchor;
  globalThis.URL = { createObjectURL: () => 'blob:x' };
  globalThis.fetch = async () => { calls++; return { ok: false, status: 400, headers: { get: () => '' } }; };
  try {
    sellerInstall();
    const a = new FakeAnchor(); a.href = 'https://seller-vn.tiktok.com/x/oec_trade_order_export/y'; a.click();
    await new Promise((r) => setTimeout(r, 20));
    const got = await sellerDrain();
    assert.deepEqual(got.errors, ['mã 400']);
    assert.equal(calls, 1);
  } finally {
    Object.assign(globalThis, { window: saved.window, URL: saved.URL, HTMLAnchorElement: saved.A, EventTarget: saved.E, fetch: saved.fetch });
  }
});
