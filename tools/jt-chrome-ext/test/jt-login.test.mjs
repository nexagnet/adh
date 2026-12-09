import test from 'node:test';
import assert from 'node:assert/strict';
import { jtDetect, jtFillOtp } from '../lib/jt-login.js';

// DOM giả tối thiểu: chỉ đủ cho jtDetect.
function page(bodyText, inputs) {
  globalThis.location = { href: 'https://khachhang.jtexpress.vn/login', pathname: '/login' };
  globalThis.document = {
    body: { innerText: bodyText },
    querySelector: () => null,
    querySelectorAll: (sel) => (sel === 'input' ? inputs : []),
  };
}
const input = (type) => ({ type, placeholder: '', name: '', autocomplete: '', maxLength: -1, offsetParent: {} });

test('hộp OTP đè lên trang đăng nhập vẫn là bước OTP', () => {
  page('Đăng nhập\nNhập mã xác thực\nMã xác minh đã được gửi đến a***@gmail.com', [input('text'), input('password')]);
  assert.equal(jtDetect().state, 'otp');
});

test('mã OTP được điền vào ô ẩn của hộp J&T, không đụng form đăng nhập', () => {
  globalThis.HTMLInputElement = class { set value(v) { this.v = v; } };
  const events = [];
  const hidden = Object.assign(new HTMLInputElement(), { focus() {}, dispatchEvent: (e) => events.push(e.type) });
  globalThis.document = {
    querySelector: (sel) => (sel === 'input.hidden-input' ? hidden : null),
    querySelectorAll: () => assert.fail('không được dò ô hay nút khác'),
  };
  assert.deepEqual(jtFillOtp('123456'), { ok: true, clicked: false });
  assert.equal(hidden.v, '123456');
  assert.deepEqual(events, ['input', 'change']);
});

test('trang đăng nhập thường vẫn là bước đăng nhập', () => {
  page('Đăng nhập\nQuên mật khẩu', [input('text'), input('password')]);
  assert.equal(jtDetect().state, 'login');
});
