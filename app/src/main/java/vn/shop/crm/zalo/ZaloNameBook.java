package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

/**
 * Ghi tên hiển thị Zalo của khách ({@code customer.zalo_name}, V90) cạnh tên trên đơn ({@code customer.name}, do bố mẹ ghi). Hai tên không bao giờ đè nhau.
 * Chỉ dùng tên trong kết quả tra số lúc gửi Tin 1, trong tin khách nhắn tới, và (23/12/2026, chủ dự án duyệt) trong lần đối chiếu danh sách bạn: không có đường gọi Zalo riêng. Khách đổi tên thì giữ tên mới nhất.
 *
 * <p>Chỉ ghi nhận: lỗi chỉ vào log (không kèm tên) rồi bỏ qua, không làm hỏng việc gửi hay nhận tin. Tên không đưa cho AI và không điền vào mẫu tin.
 */
@Service
public class ZaloNameBook {

    private static final Logger log = LoggerFactory.getLogger(ZaloNameBook.class);
    static final int NAME_MAX = 120;

    private final JdbcClient jdbc;

    public ZaloNameBook(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Tên của khách này vừa thấy trên Zalo; trống thì giữ tên đang có. */
    void seen(long customerId, String zaloName) {
        save("id = :r", customerId, zaloName);
    }

    /** Tên vừa thấy khi gửi tin; {@code refId} là mã việc gửi theo từng loại tin. */
    void seenWhenSending(Kind kind, Long refId, String zaloName) {
        if (refId != null) {
            save("id = (" + ZaloInboundGate.customerOfRefSql(kind) + ")", refId, zaloName);
        }
    }

    /** Tên của một người bạn vừa đối chiếu; chỉ ghi cho khách có lời mời của chính tài khoản đang xét mang mã Zalo này. */
    void seenAsFriend(String uid, String zaloName) {
        save("id IN (SELECT i.customer_id FROM invitation i WHERE (i.zalo_uid = :r OR i.zalo_target_uid = :r) AND "
                + ZaloAccountContext.sql("i.account_id") + ")", uid, zaloName);
    }

    private void save(String which, Object ref, String zaloName) {
        String name = clean(zaloName);
        if (name == null) {
            return;
        }
        try {
            jdbc.sql("UPDATE customer SET zalo_name = :n, zalo_name_at = now() WHERE " + which + " AND zalo_name IS DISTINCT FROM :n")
                    .param("n", name).param("r", ref).update();
        } catch (RuntimeException e) {
            log.warn("Không ghi được tên Zalo của khách: {}", e.getClass().getSimpleName());
        }
    }

    /** Bỏ ký tự điều khiển và ký tự đổi chiều chữ, gọn khoảng trắng, cắt {@value #NAME_MAX} ký tự; không còn gì thì null. */
    static String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.replaceAll("[\\p{Cc}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069]", " ").replaceAll("\\s+", " ").strip();
        if (t.codePointCount(0, t.length()) > NAME_MAX) {
            t = t.substring(0, t.offsetByCodePoints(0, NAME_MAX)).strip();
        }
        return t.isEmpty() ? null : t;
    }
}
