import test from 'node:test';
import assert from 'node:assert/strict';
import { isJtOtpMail, extractOtp, pickNewOtp, autoCommitVerdict, nextRunAt, gmailSearchUrl, gmailAccountState } from '../lib/util.js';

test('đọc mã OTP từ tiêu đề hoặc đoạn trích thư', () => {
  assert.equal(extractOtp('Mã OTP của bạn là 482913. Hiệu lực 5 phút'), '482913');
  assert.equal(extractOtp('J&T Express: mã xác thực 1234 dùng một lần'), '1234');
  assert.equal(extractOtp('Đơn 842626552576 đã giao; mã xác nhận 667788'), '667788');
  assert.equal(extractOtp('Không có mã nào ở đây'), null);
  assert.equal(extractOtp('Số 12 và 123456789012'), null);
});

const card = (label, value) => ({ label, value });
const clean = () => ({
  canCommit: true,
  cards: [card('Tổng số dòng', 36), card('Dòng hợp lệ', 36), card('Dòng lỗi', 0)],
  notices: ['Ghi chú bình thường'],
});

test('chỉ tự xác nhận khi bản xem trước sạch', () => {
  assert.equal(autoCommitVerdict(clean()).ok, true);
  assert.equal(autoCommitVerdict({ ...clean(), canCommit: false }).ok, false);
  assert.equal(autoCommitVerdict({ ...clean(), cards: [card('Dòng hợp lệ', 0), card('Dòng lỗi', 0)] }).ok, false);
  const withErr = clean();
  withErr.cards[2] = card('Dòng lỗi', 2);
  assert.match(autoCommitVerdict(withErr).reason, /2 dòng lỗi/);
  assert.equal(autoCommitVerdict({ ...clean(), notices: ['1 trạng thái chưa rõ nghĩa'] }).ok, false);
  assert.equal(autoCommitVerdict({ ...clean(), notices: ['File có đúng 500 dòng: có thể cổng của hãng đã cắt bớt đơn'] }).ok, false);
  assert.equal(autoCommitVerdict({ ...clean(), notices: ['Có dòng trùng mã vận đơn trong file'] }).ok, false);
});

test('giờ chạy kế tiếp của lịch hằng ngày', () => {
  const now = new Date(2026, 11, 2, 9, 0, 0).getTime();
  assert.equal(new Date(nextRunAt('07:30', now)).getDate(), 3);
  assert.equal(new Date(nextRunAt('07:30', now)).getHours(), 7);
  assert.equal(new Date(nextRunAt('18:15', now)).getDate(), 2);
  assert.throws(() => nextRunAt('25:00', now));
  assert.throws(() => nextRunAt('abc', now));
});

test('mở đúng tài khoản Gmail nhận OTP', () => {
  assert.equal(gmailSearchUrl('a.b@gmail.com', 'jt'), 'https://mail.google.com/mail/u/?authuser=a.b%40gmail.com#search/jt');
  assert.equal(gmailSearchUrl('', 'jt'), 'https://mail.google.com/mail/u/0/#search/jt');
  assert.equal(gmailAccountState('Kết quả tìm kiếm - A.B@gmail.com - Gmail', 'a.b@gmail.com'), 'match');
  assert.equal(gmailAccountState('Hộp thư đến (3) - khac@gmail.com - Gmail', 'a.b@gmail.com'), 'other');
  assert.equal(gmailAccountState('Gmail', 'a.b@gmail.com'), 'unknown');
});

test('chỉ đọc mã từ thư OTP của J&T, bỏ thư khác nhắc tới J&T', () => {
  const jt = '[J&T Express] Mã xác thực đăng nhập  - ... Mã xác thực đăng nhập của bạn là: 123456 Mã có hiệu lực';
  assert.equal(isJtOtpMail(jt), true);
  assert.equal(extractOtp(jt), '123456');
  assert.equal(isJtOtpMail('Re: [nexagnet/adh] fix(jt-ext): mở đúng hộp thư Gmail nhận OTP của J&T HEAD_SHA: 4821'), false);
});

test('không điền lại mã OTP đã thử, bỏ thư không phải của J&T', () => {
  const mail = (code) => `[J&T Express] Mã xác thực đăng nhập Mã xác thực đăng nhập của bạn là: ${code} Mã có hiệu lực trong vòng 90 giây`;
  const rows = ['Thư khác nhắc J&T, mã 555555', mail('111111'), mail('222222')];
  assert.equal(pickNewOtp(rows, new Set()), '111111');
  assert.equal(pickNewOtp(rows, new Set(['111111'])), '222222');
  assert.equal(pickNewOtp(rows, new Set(['111111', '222222'])), null);
  assert.equal(pickNewOtp(undefined, new Set()), null);
});
