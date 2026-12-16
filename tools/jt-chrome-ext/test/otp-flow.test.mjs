import test from 'node:test';
import assert from 'node:assert/strict';
import { awaitJtOutcome, waitForNewOtp } from '../lib/otp-flow.js';
import { jtDetect } from '../lib/jt-login.js';

// Đồng hồ giả: sleep tăng giờ, không chờ thật.
function clock() {
  let t = 0;
  return { now: () => t, sleep: async (ms) => { t += ms; } };
}

test('sau khi điền OTP, J&T chuyển trang chậm vẫn được coi là đã nhận', async () => {
  const c = clock();
  const detect = async () => (c.now() < 12000 ? { state: 'otp' } : { state: 'loading' });
  const r = await awaitJtOutcome({ detect, ...c });
  assert.equal(r.outcome, 'accepted');
  assert.ok(r.waitedMs >= 12000 && r.waitedMs < 30000);
});

test('J&T báo mã sai thì dừng chờ ngay', async () => {
  const c = clock();
  const r = await awaitJtOutcome({ detect: async () => ({ state: 'otp', otpError: true }), ...c });
  assert.equal(r.outcome, 'rejected');
  assert.equal(r.waitedMs, 0);
});

test('J&T im lặng quá hạn thì pending, không kết luận bị từ chối', async () => {
  const c = clock();
  const r = await awaitJtOutcome({ detect: async () => ({ state: 'otp' }), ...c, timeoutMs: 10000 });
  assert.equal(r.outcome, 'pending');
});

function otpDeps(c, over = {}) {
  const calls = { reload: 0, jt: 0 };
  return {
    calls,
    deps: {
      jtState: async () => { calls.jt++; return 'otp'; },
      reload: async () => { calls.reload++; },
      readNewCode: async () => ({ ready: true, code: null }),
      ...c, ...over,
    },
  };
}

test('đã đăng nhập xong giữa lúc chờ thì dừng, không tải lại Gmail nữa', async () => {
  const c = clock();
  let reloadAtLogin = -1;
  const { calls, deps } = otpDeps(c, {
    jtState: async () => { if (c.now() >= 25000) { reloadAtLogin = calls.reload; return 'loading'; } return 'otp'; },
  });
  const r = await waitForNewOtp(deps);
  assert.equal(r.moved, 'loading');
  assert.equal(calls.reload, reloadAtLogin);
  assert.ok(calls.reload <= 3, `tải lại Gmail ${calls.reload} lần là quá nhiều`);
});

test('Gmail chỉ được tải lại thưa (khoảng 10 giây một lần), không dồn dập', async () => {
  const c = clock();
  const { calls, deps } = otpDeps(c);
  const r = await waitForNewOtp(deps);
  assert.equal(r.timeout, true);
  assert.ok(calls.reload <= 12, `tải lại ${calls.reload} lần trong 2 phút`);
  assert.equal(r.reloads, calls.reload);
});

test('có thư mã mới thì trả mã', async () => {
  const c = clock();
  let n = 0;
  const { deps } = otpDeps(c, { readNewCode: async () => (++n < 4 ? { ready: false } : { ready: true, code: '123456' }) });
  const r = await waitForNewOtp(deps);
  assert.equal(r.code, '123456');
});

test('nút dừng của người dùng cắt vòng chờ', async () => {
  const c = clock();
  let n = 0;
  const { deps } = otpDeps(c, { cancel: () => { if (++n > 3) throw new Error('Đã dừng theo yêu cầu.'); } });
  await assert.rejects(waitForNewOtp(deps), /Đã dừng/);
});

test('jtDetect nhận ra lời báo mã OTP sai, nhưng hộp OTP bình thường thì không', () => {
  const mk = (text) => {
    globalThis.location = { href: 'https://khachhang.jtexpress.vn/login', pathname: '/login' };
    const inp = { type: 'text', placeholder: '', name: '', autocomplete: '', maxLength: 6, offsetParent: {} };
    globalThis.document = { body: { innerText: text }, querySelector: () => null, querySelectorAll: (s) => (s === 'input' ? [inp] : []) };
    return jtDetect();
  };
  assert.equal(mk('Nhập mã xác thực\nMã xác thực không đúng').otpError, true);
  assert.equal(mk('Nhập mã xác thực\nMã OTP đã hết hạn').otpError, true);
  const ok = mk('Nhập mã xác thực\nMã xác thực đã được gửi đến a***@gmail.com. Hiệu lực OTP 90 giây. Sai email? Gửi lại');
  assert.equal(ok.state, 'otp');
  assert.equal(ok.otpError, false);
});
