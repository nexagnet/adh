import test from 'node:test';
import assert from 'node:assert/strict';
import { JtLoggedOut, retryAfterLogout } from '../lib/util.js';

const kicked = (times) => {
  let n = 0;
  return async () => { if (n++ < times) throw new JtLoggedOut('bị đá'); return 'xong'; };
};

test('bị J&T đăng xuất phiên cũ thì đăng nhập lại rồi chạy tiếp', async () => {
  let logins = 0;
  assert.equal(await retryAfterLogout(kicked(1), async () => { logins++; }), 'xong');
  assert.equal(logins, 1);
});

test('không đăng nhập lại mãi, và không tự đăng nhập khi chưa lưu tài khoản', async () => {
  let logins = 0;
  await assert.rejects(retryAfterLogout(kicked(9), async () => { logins++; }), JtLoggedOut);
  assert.equal(logins, 2);
  await assert.rejects(retryAfterLogout(kicked(1), null), JtLoggedOut);
});

test('lỗi khác thì ném ngay, không đăng nhập lại', async () => {
  await assert.rejects(retryAfterLogout(async () => { throw new Error('khác'); }, async () => assert.fail('không được gọi')), /khác/);
});
