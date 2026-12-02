// Các hàm chạy TRONG tab Gmail đã đăng nhập (chrome.scripting.executeScript) để lấy mã OTP.
// Chỉ đọc DANH SÁCH thư (tiêu đề và đoạn trích của vài thư đầu), không mở thư, không gửi, không xóa, không đánh dấu.
// Mỗi hàm phải tự đủ (không dùng biến ngoài).

/** Chụp "dấu vân tay" của các thư đang hiện đầu danh sách, để sau đó biết thư nào là thư mới. */
export function gmailSnapshot() {
  const rows = [...document.querySelectorAll('tr.zA')].slice(0, 10);
  return rows.map((r) => `${(r.querySelector('.bog') || {}).innerText || ''}|${(r.querySelector('.y2') || {}).innerText || ''}|${(r.querySelector('.xW') || {}).innerText || ''}`);
}

/**
 * Trả về chữ (tiêu đề + đoạn trích) của các thư đầu danh sách mà trước đó chưa có (so với snapshot).
 * rowsFound cho biết danh sách đã hiện chưa (0 nghĩa là Gmail chưa tải xong hoặc đang ở màn khác).
 */
export function gmailNewRows(snapshot) {
  const rows = [...document.querySelectorAll('tr.zA')].slice(0, 10);
  const seen = new Set(snapshot || []);
  const fresh = [];
  for (const r of rows) {
    const subject = (r.querySelector('.bog') || {}).innerText || '';
    const snippet = (r.querySelector('.y2') || {}).innerText || '';
    const when = (r.querySelector('.xW') || {}).innerText || '';
    if (!seen.has(`${subject}|${snippet}|${when}`)) fresh.push(`${subject} ${snippet}`);
  }
  return { rowsFound: rows.length, fresh };
}
