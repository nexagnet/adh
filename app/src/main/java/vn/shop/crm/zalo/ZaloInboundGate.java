package vn.shop.crm.zalo;

import org.springframework.jdbc.core.simple.JdbcClient;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

/**
 * Chốt "khách còn tin chưa xử lý" (ADR-0003 mục 5.1). Khách nhắn tới mà tin đó chưa xử lý xong (đang chờ, hoặc đã thử hết số lần mà vẫn lỗi)
 * thì KHÔNG gửi gì và không thêm họ vào đâu: tin đó có thể là lời từ chối hay phàn nàn chưa ai đọc. Thả tim không bị chốt (không gửi chữ,
 * đi cùng việc xử lý chính tin đó). Chốt mở khi mọi tin của khách đã xử lý xong, hoặc người thật bấm đã xem.
 *
 * <p>Hai cách dùng: {@link #clearSql} lọc ngay trong truy vấn chọn khách để khách bị chốt không chiếm hết chỗ của người khác;
 * {@link #waiting} kiểm lại cho đúng một việc ngay trước khi chạm Zalo.
 */
public final class ZaloInboundGate {

    private static final String WAITING = """
            SELECT 1 FROM zalo_inbound_task gt JOIN zalo_message gm ON gm.id = gt.message_id
            WHERE gt.state IN ('PENDING', 'FAILED') AND gm.customer_id = """;

    private ZaloInboundGate() {
    }

    /**
     * Điều kiện nối vào WHERE: khách ở cột {@code customerIdColumn} không còn tin chờ. Cột PHẢI có tên bảng đứng trước (ví dụ
     * {@code i.customer_id}); chỉ nhận tên cột viết trong mã, không bao giờ nhận dữ liệu người dùng.
     */
    public static String clearSql(String customerIdColumn) {
        return " AND NOT EXISTS (" + WAITING + " " + customerIdColumn + ") ";
    }

    /** Câu lấy mã khách của một việc gửi: mỗi loại tin dùng một loại mã (câu trợ lý, việc khách quay lại, còn lại là lời mời). */
    static String customerOfRefSql(Kind kind) {
        return switch (kind) {
            case REPLY -> "SELECT customer_id FROM reply_draft WHERE id = :r";
            case WELCOME -> "SELECT customer_id FROM comeback WHERE id = :r";
            default -> "SELECT customer_id FROM invitation WHERE id = :r";
        };
    }

    /** Khách của việc gửi này còn tin chờ không. {@code refId} rỗng (chưa chọn khách) thì không chốt. */
    static boolean waiting(JdbcClient jdbc, Kind kind, Long refId) {
        if (refId == null) {
            return false;
        }
        return jdbc.sql("SELECT EXISTS (" + WAITING + " (" + customerOfRefSql(kind) + "))")
                .param("r", refId).query(Boolean.class).single();
    }
}
