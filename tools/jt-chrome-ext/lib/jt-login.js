// Các hàm chạy TRONG tab J&T (chrome.scripting.executeScript, world MAIN) để tự đăng nhập bằng tài khoản
// bạn đã lưu trong extension. Mỗi hàm phải tự đủ (không dùng biến ngoài).
// Extension KHÔNG né captcha: gặp captcha thì dừng và báo bạn tự xử lý.

/**
 * Nhận biết trang J&T đang ở đâu. Trả về cấu trúc ô nhập (loại, gợi ý, tên; KHÔNG có giá trị) để dễ chẩn đoán.
 * state: 'orders' | 'login' | 'otp' | 'captcha' | 'loading'
 */
export function jtDetect() {
  const visible = (el) => !!(el && el.offsetParent !== null);
  const inputs = [...document.querySelectorAll('input')].filter(visible);
  const text = document.body ? document.body.innerText : '';
  const describe = (i) => ({ type: i.type, placeholder: i.placeholder || '', name: i.name || '', autocomplete: i.autocomplete || '', maxLength: i.maxLength });
  const hasOrders = !!document.querySelector('input.ccmvn-range-input');
  const password = inputs.find((i) => i.type === 'password');
  const otpHint = /otp|mã xác (thực|minh|nhận)|one-time/i;
  const otpInput = inputs.find((i) => otpHint.test(`${i.placeholder} ${i.name} ${i.autocomplete}`));
  const digitBoxes = inputs.filter((i) => i.maxLength === 1);
  // Widget captcha (Tencent) luôn có sẵn trong DOM nhưng ẩn (visibility hidden, nằm ngoài màn hình); chỉ tính khi đang hiện thật.
  const onScreen = (el) => {
    if (!visible(el)) return false;
    const r = el.getBoundingClientRect();
    return getComputedStyle(el).visibility !== 'hidden' && r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < window.innerHeight;
  };
  const captchaEl = [...document.querySelectorAll('iframe[src*="captcha" i], #tCaptchaDyContent, [class*="captcha" i], [id*="captcha" i]')].some(onScreen);
  const captchaText = /kéo (thanh )?trượt|trượt để|xác minh bạn không phải|không phải (là )?robot/i.test(text);
  let state = 'loading';
  if (hasOrders) state = 'orders';
  else if (otpInput || digitBoxes.length >= 4 || (!password && inputs.length >= 1 && otpHint.test(text))) state = 'otp';
  else if (password) state = 'login';
  else if (captchaEl || captchaText) state = 'captcha';
  return {
    state,
    url: location.href,
    path: location.pathname,
    hasCaptcha: captchaEl || captchaText,
    inputs: inputs.map(describe),
    buttons: [...document.querySelectorAll('button')].filter(visible).map((b) => b.innerText.trim()).filter(Boolean).slice(0, 12),
  };
}

/** Email của tài khoản J&T đang đăng nhập (nơi J&T gửi OTP). Chỉ lấy đúng trường email, null nếu không có. */
export function jtAccountEmail() {
  try {
    const email = String(JSON.parse(localStorage.getItem('userData'))?.email || '').trim();
    return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ? email : null;
  } catch { return null; }
}

/** Điền tên đăng nhập và mật khẩu đã lưu rồi bấm "Đăng nhập". */
export function jtFillLogin(user, pass) {
  const visible = (el) => !!(el && el.offsetParent !== null);
  const set = (el, value) => {
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    el.focus(); setter.call(el, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
  };
  const inputs = [...document.querySelectorAll('input')].filter(visible);
  const password = inputs.find((i) => i.type === 'password');
  const userInput = inputs.find((i) => i !== password && ['text', 'tel', 'email', ''].includes(i.type));
  if (!password || !userInput) return { ok: false, reason: 'Không thấy ô tên đăng nhập hoặc mật khẩu.' };
  set(userInput, user);
  set(password, pass);
  const btn = [...document.querySelectorAll('button')].filter(visible).find((b) => /^\s*Đăng nhập\s*$/i.test(b.innerText));
  if (!btn) return { ok: false, reason: 'Không thấy nút Đăng nhập.' };
  btn.click();
  return { ok: true };
}

/** Điền mã OTP (một ô, hoặc mỗi chữ số một ô) rồi bấm nút xác nhận nếu có. */
export function jtFillOtp(code) {
  const visible = (el) => !!(el && el.offsetParent !== null);
  const set = (el, value) => {
    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
    el.focus(); setter.call(el, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
  };
  const inputs = [...document.querySelectorAll('input')].filter(visible);
  const otpHint = /otp|mã xác (thực|minh|nhận)|one-time/i;
  const boxes = inputs.filter((i) => i.maxLength === 1);
  if (boxes.length >= code.length) {
    code.split('').forEach((d, i) => set(boxes[i], d));
  } else {
    const one = inputs.find((i) => otpHint.test(`${i.placeholder} ${i.name} ${i.autocomplete}`)) || inputs.find((i) => i.type !== 'password');
    if (!one) return { ok: false, reason: 'Không thấy ô nhập OTP.' };
    set(one, code);
  }
  const btn = [...document.querySelectorAll('button')].filter(visible).find((b) => /Xác nhận|Xác thực|Đăng nhập|Tiếp tục|Gửi/i.test(b.innerText));
  if (btn) btn.click();
  return { ok: true, clicked: !!btn };
}
