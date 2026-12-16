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
  // J&T hỏi OTP bằng hộp thoại đè lên trang đăng nhập (ô mật khẩu vẫn còn phía sau), nên nhận theo chữ của hộp.
  const otpDialog = /nhập mã xác (thực|minh|nhận)|mã xác (thực|minh|nhận) đã được gửi|hiệu lực otp/i.test(text);
  // J&T báo mã sai/hết hạn ngay trong hộp OTP: để extension biết mã đã bị từ chối (khác với "chưa phản hồi").
  const otpError = otpDialog && /(mã|otp)(\s+xác\s+(thực|minh|nhận))?(\s+(bạn\s+)?(đã\s+)?nhập)?\s*(không\s+(đúng|chính xác|hợp lệ)|sai(?!\p{L})|đã\s+hết\s+(hạn|hiệu lực))|(otp|code)\s+(is\s+)?(incorrect|invalid|expired)/iu.test(text);
  let state = 'loading';
  // Lúc J&T đá về /login, ô ngày của trang cũ có thể còn trong DOM một nhịp: đừng coi là đã đăng nhập.
  if (hasOrders && !/^\/login/i.test(location.pathname)) state = 'orders';
  else if (otpDialog || otpInput || digitBoxes.length >= 4 || (!password && inputs.length >= 1 && otpHint.test(text))) state = 'otp';
  else if (password) state = 'login';
  else if (captchaEl || captchaText) state = 'captcha';
  return {
    state,
    url: location.href,
    path: location.pathname,
    hasCaptcha: captchaEl || captchaText,
    otpError,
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
  // Hộp OTP của J&T (xem trên trang thật 09/12/2026): 6 ô vuông chỉ là hình vẽ, chữ số gõ vào MỘT ô ẩn
  // "hidden-input"; đủ số thì J&T tự gửi, không có nút xác nhận.
  const hidden = document.querySelector('input.hidden-input');
  if (hidden) {
    set(hidden, code);
    return { ok: true, clicked: false };
  }
  const otpHint = /otp|mã xác (thực|minh|nhận)|one-time/i;
  // Nếu có hộp thoại OTP thì chỉ làm việc BÊN TRONG hộp, không đụng ô và nút đăng nhập phía sau.
  const title = /nhập mã xác (thực|minh|nhận)|mã xác (thực|minh|nhận) đã được gửi|hiệu lực otp/i;
  const says = (el) => title.test(el.innerText || '');
  let scope = [...document.querySelectorAll('body *')].find((el) => visible(el) && says(el) && ![...el.children].some(says));
  const inDialog = !!scope;
  while (scope && !scope.querySelector('input:not([type="hidden"])')) scope = scope.parentElement;
  if (inDialog && (!scope || scope.querySelector('input[type="password"]'))) return { ok: false, reason: 'Không thấy ô nhập OTP trong hộp mã xác thực của J&T.' };
  const root = scope || document;
  // Trong hộp thoại, ô OTP có thể bị làm trong suốt hoặc ẩn sau ô vẽ, nên không lọc theo hiển thị.
  const inputs = [...root.querySelectorAll('input:not([type="hidden"])')].filter((i) => inDialog || visible(i));
  const single = inputs.filter((i) => i.maxLength === 1);
  const boxes = inDialog && inputs.length >= code.length ? inputs : single;
  if (boxes.length >= code.length) {
    code.split('').forEach((d, i) => set(boxes[i], d));
  } else {
    const one = inputs.find((i) => otpHint.test(`${i.placeholder} ${i.name} ${i.autocomplete}`)) || inputs.find((i) => i.type !== 'password');
    if (!one) return { ok: false, reason: 'Không thấy ô nhập OTP.' };
    set(one, code);
  }
  const btn = [...root.querySelectorAll('button')].filter(visible).find((b) => /Xác nhận|Xác thực|Đăng nhập|Tiếp tục|Gửi/i.test(b.innerText));
  if (btn) btn.click();
  return { ok: true, clicked: !!btn };
}
