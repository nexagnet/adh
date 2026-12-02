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
 * <p>Sổ này CHỈ GHI NHẬN, không bao giờ gửi gì. Ghi tin đã GỬI không bao giờ làm hỏng việc gửi: lỗi chỉ vào log (không kèm nội dung, mã Zalo hay số
 * điện thoại) rồi bỏ qua. Tin khách NHẮN TỚI thì ghi chặt qua {@link #keepIn} (ADR-0003 mục 3): đây là nơi duy nhất giữ tin chờ xử lý, nên lỗi được
 * ném lên để bên đọc kéo lại tin đó. Mọi dòng gắn với tài khoản đang làm việc ({@link ZaloAccountContext}) và với MỘT khách.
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
            return keepIn(customerId, text, at, seq).added();
        } catch (RuntimeException e) {
            log.warn("Không ghi được tin khách nhắn vào lịch sử: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** Mã dòng của một tin đến; {@code added} là true khi lần gọi này vừa thêm dòng đó. */
    record Kept(long id, boolean added) {
    }

    /**
     * Ghi CHẶT một tin đến (ADR-0003 mục 3): lỗi thì ném ra để bên đọc không tăng con trỏ. Đọc lại cùng một tin trả đúng dòng cũ.
     * {@code text} không được trống.
     */
    Kept keepIn(long customerId, String text, Instant at, long seq) {
        String body = clip(text);
        // Số thứ tự cũ bị cầu nối dùng lại cho một tin KHÁC (cầu nối mất trạng thái): nhả số ở dòng cũ để tin mới không bị coi là đã có.
        jdbc.sql("""
                        UPDATE zalo_message SET bridge_seq = NULL
                        WHERE account_id = :acct AND direction = 'IN' AND bridge_seq = :seq AND (customer_id <> :c OR body <> :b)""")
                .param("acct", ZaloAccountContext.current()).param("seq", seq).param("c", customerId).param("b", body).update();
        Optional<Long> added = jdbc.sql("""
                        INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at, bridge_seq)
                        VALUES (:acct, :c, 'IN', 'KHACH', :b, :at, :seq)
                        ON CONFLICT (account_id, bridge_seq) WHERE direction = 'IN' AND bridge_seq IS NOT NULL DO NOTHING
                        RETURNING id""")
                .param("acct", ZaloAccountContext.current()).param("c", customerId).param("b", body)
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC)).param("seq", seq).query(Long.class).optional();
        if (added.isPresent()) {
            return new Kept(added.get(), true);
        }
        long id = jdbc.sql("SELECT id FROM zalo_message WHERE account_id = :acct AND direction = 'IN' AND bridge_seq = :seq")
                .param("acct", ZaloAccountContext.current()).param("seq", seq).query(Long.class).single();
        return new Kept(id, false);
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
