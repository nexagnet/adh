package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * Sổ lịch sử tin nhắn 1:1 giữa tài khoản Zalo phụ và khách (bảng {@code zalo_message}, V75), để người thật XEM lại cuộc trò chuyện ở trang Adh và để
 * AI biết khách đã nói gì. Chủ dự án duyệt 01/12/2026: lưu nội dung NGUYÊN VĂN, giữ {@value #KEEP_DAYS} ngày, chỉ khách đang có trong Adh.
 *
 * <p>Sổ này CHỈ GHI NHẬN, không bao giờ gửi gì và không bao giờ làm hỏng việc gửi hay nhận tin: mọi lỗi ghi sổ chỉ vào log (không kèm nội dung, mã Zalo
 * hay số điện thoại) rồi bỏ qua. Mọi dòng gắn với tài khoản đang làm việc ({@link ZaloAccountContext}) và với MỘT khách.
 */
@Service
public class ZaloMessageJournal {

    private static final Logger log = LoggerFactory.getLogger(ZaloMessageJournal.class);

    public static final int KEEP_DAYS = 90;
    static final int BODY_MAX = 2000;

    private final JdbcClient jdbc;

    public ZaloMessageJournal(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Nguồn của một dòng, khớp ràng buộc CHECK của bảng. */
    static String sourceOf(Kind kind) {
        return switch (kind) {
            case INVITE -> "TIN_1";
            case FOLLOWUP2, FOLLOWUP3 -> "TIN_NHAC";
            case LINK -> "TIN_LINK";
            case REPLY -> "TRO_LY_AI";
            case WELCOME -> "TIN_MAU";
            case FRIEND -> "LOI_MOI_KET_BAN";
            case ASK_FRIEND -> "NHO_KET_BAN";
            case UNDO_FRIEND, ACCEPT_FRIEND -> null; // không có chữ gửi cho khách
        };
    }

    /**
     * Khách nhắn tới. {@code seq} là số thứ tự cầu nối cấp: đọc lại cùng một tin không ghi hai lần.
     *
     * @return true chỉ khi vừa thêm một dòng MỚI (không trống, chưa ghi trước đó, không lỗi)
     */
    public boolean in(long customerId, String text, Instant at, long seq) {
        if (text == null || text.isBlank()) {
            return false;
        }
        try {
            return jdbc.sql("""
                            INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at, bridge_seq)
                            VALUES (:acct, :c, 'IN', 'KHACH', :b, :at, :seq)
                            ON CONFLICT (account_id, bridge_seq) WHERE direction = 'IN' AND bridge_seq IS NOT NULL DO NOTHING""")
                    .param("acct", ZaloAccountContext.current()).param("c", customerId).param("b", clip(text))
                    .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC)).param("seq", seq).update() == 1;
        } catch (RuntimeException e) {
            log.warn("Không ghi được tin khách nhắn vào lịch sử: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Hệ thống vừa gửi xong một tin (bên gọi chỉ gọi khi đã gửi được). {@code refId} theo từng loại tin: câu trợ lý là mã việc trả lời, tin mẫu là mã
     * việc khách quay lại, các loại còn lại là mã lời mời.
     */
    public void out(Kind kind, Long refId, String text, Instant at) {
        String source = sourceOf(kind);
        if (source == null || refId == null || text == null || text.isBlank()) {
            return;
        }
        try {
            Optional<Long> customer = jdbc.sql(switch (kind) {
                        case REPLY -> "SELECT customer_id FROM reply_draft WHERE id = :r";
                        case WELCOME -> "SELECT customer_id FROM comeback WHERE id = :r";
                        default -> "SELECT customer_id FROM invitation WHERE id = :r";
                    }).param("r", refId).query(Long.class).optional();
            if (customer.isEmpty()) {
                log.warn("Không tìm thấy khách để ghi tin đã gửi vào lịch sử: loại tin {}", kind); // chỉ ghi loại tin, không ghi mã hay nội dung
                return;
            }
            jdbc.sql("""
                            INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at)
                            VALUES (:acct, :c, 'OUT', :s, :b, :at)""")
                    .param("acct", ZaloAccountContext.current()).param("c", customer.get()).param("s", source).param("b", clip(text))
                    .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC)).update();
        } catch (RuntimeException e) {
            log.warn("Không ghi được tin đã gửi vào lịch sử: {}", e.getClass().getSimpleName());
        }
    }

    /** Xóa tin quá {@value #KEEP_DAYS} ngày. */
    public int purgeOld() {
        return jdbc.sql("DELETE FROM zalo_message WHERE at < now() - make_interval(days => :d)").param("d", KEEP_DAYS).update();
    }

    private static String clip(String s) {
        String t = s.strip();
        return t.length() <= BODY_MAX ? t : t.substring(0, BODY_MAX);
    }
}
