import test from 'node:test';
import assert from 'node:assert/strict';
import { jtDetect } from '../lib/jt-login.js';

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

test('trang đăng nhập thường vẫn là bước đăng nhập', () => {
  page('Đăng nhập\nQuên mật khẩu', [input('text'), input('password')]);
  assert.equal(jtDetect().state, 'login');
});
