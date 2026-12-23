// Gọi API chỉ đọc của adh. Chỉ GET, chỉ bốn đường dẫn viết sẵn, không ghi log hay đĩa.
export const TOOLS = [
  {
    name: 'adh_gioi_thieu',
    path: '/about',
    title: 'Giới thiệu adh',
    description:
      'Mô tả adh làm gì, nghĩa của từng chỉ số và cách đọc cho đúng. Đọc công cụ này trước khi giải thích số liệu từ các công cụ adh khác.',
  },
  {
    name: 'adh_tong_quan',
    path: '/overview',
    title: 'Tổng quan adh',
    description:
      'Số khách theo phân loại và theo miền, phễu lời mời vào nhóm Zalo, tóm tắt 7 ngày qua và những điều bất thường. Dùng cho câu hỏi như "tuần này thế nào", "bao nhiêu khách đã vào nhóm".',
  },
  {
    name: 'adh_suc_khoe_zalo',
    path: '/health',
    title: 'Tình trạng Zalo',
    description:
      'Tình trạng từng tài khoản Zalo phụ: tin gửi theo ngày, lỗi theo mã, nhóm, phó nhóm và cảnh báo đang mở. Dùng khi hỏi vì sao không gửi được tin hoặc tài khoản có ổn không.',
  },
  {
    name: 'adh_nhap_don',
    path: '/imports',
    title: 'Nhập đơn',
    description:
      '20 lần nhập file đơn gần nhất (thời gian, số dòng lỗi, đơn mới) và số đơn theo trạng thái của từng hãng vận chuyển. Dùng khi hỏi đã nhập đơn chưa hoặc file có lỗi không.',
  },
];

const HINTS = {
  401: 'Mã truy cập sai, đã thu hồi hoặc hết hạn. Mở adh, menu Khác, mục Trợ lý Claude trên PC để tạo mã mới, rồi dán vào cài đặt của tiện ích.',
  404: 'API cho trợ lý đang tắt trên máy chủ adh.',
  429: 'Gọi quá nhiều, đợi một phút rồi thử lại.',
};

/** Địa chỉ gốc hợp lệ, hoặc ném lỗi. Chỉ nhận https vì mã truy cập đi kèm mỗi lượt gọi. */
export function baseUrl(raw) {
  let url;
  try {
    url = new URL(String(raw ?? '').trim());
  } catch {
    throw new Error('Địa chỉ trang adh chưa đúng. Ví dụ: https://ten-mien-cua-adh');
  }
  if (url.protocol !== 'https:') throw new Error('Địa chỉ trang adh phải bắt đầu bằng https://');
  return url.origin;
}

export async function read(path, { url, token, fetch = globalThis.fetch, timeoutMs = 20_000 }) {
  const target = `${baseUrl(url)}/api/ro/v1${path}`;
  const key = String(token ?? '').trim();
  if (!/^adh_ro_[A-Za-z0-9_-]+$/.test(key)) throw new Error('Chưa có mã truy cập đúng dạng (bắt đầu bằng adh_ro_). ' + HINTS[401]);
  let res;
  try {
    // redirect: 'error' để mã truy cập không bao giờ theo chuyển hướng sang nơi khác.
    res = await fetch(target, {
      method: 'GET',
      headers: { Authorization: `Bearer ${key}` },
      redirect: 'error',
      signal: AbortSignal.timeout(timeoutMs),
    });
  } catch {
    throw new Error('Không nối được tới adh. Kiểm tra mạng và địa chỉ trang adh trong cài đặt tiện ích.');
  }
  if (!res.ok) throw new Error(HINTS[res.status] ?? `adh trả lỗi ${res.status}. Thử lại sau vài phút.`);
  return res.text();
}
