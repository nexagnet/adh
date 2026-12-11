// Test các hàm chạy trong tab TikTok Seller Center, trên DOM giả (linkedom). Không nối TikTok thật.
import test from 'node:test';
import assert from 'node:assert/strict';
import { parseHTML } from 'linkedom';
import { sellerState, sellerClick, sellerInstall, sellerDrain } from '../lib/seller-page.js';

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
  for (const b of document.querySelectorAll('button, a, [role="button"]')) b.click = () => clicked.push(b.textContent.trim());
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
  let ctx = load('<a href="/app">Tải xuống</a><button>Xuất</button>');
  assert.equal(sellerClick('download').ok, false);
  assert.equal(ctx.clicked.length, 0);
  ctx = load('<a>Tải xuống</a><div class="arco-drawer"><button>Tải xuống</button></div>');
  assert.deepEqual(sellerClick('download'), { ok: true, label: 'Tải xuống' });
  assert.equal(ctx.clicked.length, 1);
});

test('việc lạ bị từ chối', () => {
  load('<button>Hủy đơn</button>');
  assert.equal(sellerClick('cancel-order').ok, false);
});

test('bộ bắt file ghi lại Blob và đường dẫn tải, mỗi cái một lần', async () => {
  // Môi trường trình duyệt giả tối thiểu: sellerInstall vá URL.createObjectURL, HTMLAnchorElement.click và EventTarget.dispatchEvent.
  class FakeEventTarget { dispatchEvent() { return true; } }
  class FakeAnchor extends FakeEventTarget {
    constructor(attrs) { super(); this.attrs = attrs; this.href = ''; this.download = attrs.download ?? ''; }
    hasAttribute(n) { return n in this.attrs; }
    click() { this.clicks = (this.clicks ?? 0) + 1; }
  }
  const saved = { window: globalThis.window, URL: globalThis.URL, A: globalThis.HTMLAnchorElement, E: globalThis.EventTarget };
  globalThis.window = {};
  globalThis.EventTarget = FakeEventTarget;
  globalThis.HTMLAnchorElement = FakeAnchor;
  globalThis.URL = { createObjectURL: (b) => `blob:test/${b.size}` };
  // FileReader giả: đọc Blob rồi trả data URL như trình duyệt.
  globalThis.FileReader = class {
    readAsDataURL(blob) { blob.arrayBuffer().then((ab) => { this.result = `data:;base64,${Buffer.from(ab).toString('base64')}`; this.onload(); }); }
  };
  try {
    assert.equal(sellerInstall(), true);
    assert.equal(sellerInstall(), true, 'cài hai lần không vá chồng');
    const a = new FakeAnchor({ download: '' });
    a.href = URL.createObjectURL(new Blob(['Tracking ID,Product Name\nJT1,Áo']));
    a.click();
    const b = new FakeAnchor({ download: '' });
    b.href = 'https://cdn.example/export/don.csv?sig=1';
    b.click(); b.click();
    const c = new FakeAnchor({});
    c.href = 'https://seller-vn.tiktok.com/help'; // liên kết thường, không phải tải file
    c.click();
    const got = await sellerDrain();
    assert.equal(got.files.length, 1);
    assert.equal(Buffer.from(got.files[0].b64, 'base64').toString('utf8'), 'Tracking ID,Product Name\nJT1,Áo');
    assert.deepEqual(got.urls.map((u) => u.url), ['https://cdn.example/export/don.csv?sig=1']);
    const again = await sellerDrain();
    assert.equal(again.files.length + again.urls.length, 0);
  } finally {
    delete globalThis.FileReader;
    Object.assign(globalThis, { window: saved.window, URL: saved.URL, HTMLAnchorElement: saved.A, EventTarget: saved.E });
  }
});
