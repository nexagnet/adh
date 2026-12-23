package vn.shop.crm.zalo;

import java.time.Instant;
import java.util.List;

/**
 * Việc thứ bảy của bộ nối (D19): đọc tin nhắn RIÊNG (1-1) mà người đã nhận Tin 1 hoặc Tin 2 gửi lại cho tài khoản phụ, để AI nhận ra khách
 * từ chối. Chỉ đọc. Cầu nối tự lọc: tin của người chưa từng nhận tin của hệ thống bị bỏ ngay ở đó. Không đọc tin nhóm, không đọc lịch sử.
 * Chỉ {@link ZaloInboxService} được gọi giao diện này; nội dung tin không bao giờ vào log.
 */
public interface ZaloInboxReader {

    /**
     * @param seq  số thứ tự tăng dần do cầu nối cấp; Adh nhớ số lớn nhất đã xử lý
     * @param text nội dung (tối đa 500 ký tự), CHƯA che: phải qua PiiMasker trước khi đưa cho AI hoặc lưu
     * @param zaloName tên hiển thị Zalo của người gửi, null khi không có; không bao giờ đưa cho AI hay vào log
     */
    record Inbound(long seq, String uid, String text, Instant at, String zaloName) {
        public Inbound(long seq, String uid, String text, Instant at) {
            this(seq, uid, text, at, null);
        }
    }

    /**
     * Loại của tin KHÔNG phải chữ. Hệ thống không đọc nội dung, đường dẫn hay tệp: chỉ ghi một dòng cố định và chuyển người thật.
     * Tên phải khớp {@code MEDIA_KINDS} ở cầu nối. Khách tự gõ đúng dòng này thì cũng chỉ là được chuyển người thật.
     */
    enum Media {
        ANH("[Khách gửi ảnh]"),
        NHAN_DAN("[Khách gửi nhãn dán]"),
        GHI_AM("[Khách gửi ghi âm]"),
        VIDEO("[Khách gửi video]"),
        TEP("[Khách gửi tệp]"),
        KHAC("[Khách gửi liên kết, danh thiếp, vị trí hoặc cuộc gọi]");

        private final String text;

        Media(String text) {
            this.text = text;
        }

        String text() {
            return text;
        }

        /** Dòng cố định cho một loại cầu nối báo; loại lạ trả chuỗi rỗng (bỏ qua, không đoán). */
        static String textFor(String kind) {
            for (Media m : values()) {
                if (m.name().equals(kind)) {
                    return m.text;
                }
            }
            return "";
        }

        static boolean isPlaceholder(String text) {
            for (Media m : values()) {
                if (m.text.equals(text)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Kết quả một lần kéo.
     *
     * @param ok       cầu nối trả lời được và đang bật đọc tin; false thì KHÔNG được coi là "không có tin mới"
     * @param messages tin mới, tăng dần; rỗng khi không có tin hoặc khi {@code ok} là false
     */
    record Pull(boolean ok, List<Inbound> messages) {
        public static Pull of(List<Inbound> messages) {
            return new Pull(true, messages);
        }

        public static Pull failed() {
            return new Pull(false, List.of());
        }
    }

    /** Tin mới có số thứ tự lớn hơn {@code afterSeq}. Không bao giờ ném lỗi: tắt hoặc không gọi được thì {@code ok} là false. */
    Pull inbound(long afterSeq);
}
