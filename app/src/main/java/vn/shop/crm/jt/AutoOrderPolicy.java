package vn.shop.crm.jt;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.order.Money;
import vn.shop.crm.order.Order;
import vn.shop.crm.order.OrderService;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Điều kiện, trần và công tắc của việc TỰ TẠO đơn trên J&T (không có người bấm). Mặc định TẮT. Giá trị trần là mặc định chủ shop chỉnh được.
 * Chưa có đường nào gọi tự tạo cho tới khi làm xong chốt đơn qua tin nhắn; lớp này giữ sẵn chốt chặn và có test.
 */
@Service
public class AutoOrderPolicy {

    private static final String ENABLED = "order.auto.enabled";
    private static final String STOP_REASON = "order.auto.stop_reason";
    private static final String MAX_ITEMS = "order.auto.max_items";
    private static final String MAX_VALUE = "order.auto.max_value";
    private static final String PER_CUSTOMER = "order.auto.per_customer_day";
    private static final String PER_DAY = "order.auto.per_day";
    private static final String FAIL_STREAK = "order.auto.fail_streak";

    static final int FAILS_TO_STOP = 3;
    static final int WRONG_PER_DAY_TO_STOP = 2;
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    public record Caps(int maxItems, int maxValue, int perCustomerDay, int perDay) {
        public String maxValueText() {
            return Money.format(maxValue);
        }
    }

    private final AppSettings settings;
    private final JdbcClient jdbc;
    private final OrderService orders;

    public AutoOrderPolicy(AppSettings settings, JdbcClient jdbc, OrderService orders) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.orders = orders;
    }

    public boolean enabled() {
        return settings.flag(ENABLED);
    }

    public String stopReason() {
        return settings.get(STOP_REASON).orElse("");
    }

    public void enable(String by) {
        settings.set(STOP_REASON, "", by);
        settings.set(FAIL_STREAK, "0", by);
        settings.set(ENABLED, "true", by);
    }

    /** Nút "Dừng tạo đơn tự động" và việc tự hạ nấc. */
    public void stop(String reason, String by) {
        settings.set(STOP_REASON, reason, by);
        settings.set(ENABLED, "false", by);
    }

    public Caps caps() {
        return new Caps(number(MAX_ITEMS, 3), number(MAX_VALUE, 1_000_000), number(PER_CUSTOMER, 1), number(PER_DAY, 20));
    }

    public void saveCaps(int maxItems, int maxValue, int perCustomerDay, int perDay, String by) {
        if (maxItems < 1 || maxItems > 20 || maxValue < 1_000 || maxValue > OrderService.MAX_GOODS_VALUE
                || perCustomerDay < 1 || perCustomerDay > 5 || perDay < 0 || perDay > 200) {
            throw new ImportException("Trần ngoài khoảng cho phép: món 1 đến 20, giá trị 1.000 đến 30.000.000, mỗi khách 1 đến 5, mỗi ngày 0 đến 200.");
        }
        settings.set(MAX_ITEMS, String.valueOf(maxItems), by);
        settings.set(MAX_VALUE, String.valueOf(maxValue), by);
        settings.set(PER_CUSTOMER, String.valueOf(perCustomerDay), by);
        settings.set(PER_DAY, String.valueOf(perDay), by);
    }

    /** Vì sao đơn này KHÔNG được tự tạo; rỗng là được. Gọi trong giao dịch đã khóa để hai đơn không cùng lọt qua trần. */
    public List<String> blockers(Order o) {
        List<String> out = new ArrayList<>();
        if (!enabled()) {
            out.add("Tự tạo đơn đang tắt.");
        }
        out.addAll(orders.problems(o));
        Caps caps = caps();
        if (o.itemCount() > caps.maxItems()) {
            out.add("Quá " + caps.maxItems() + " món trong một đơn.");
        }
        if (o.goodsValue() > caps.maxValue()) {
            out.add("Giá trị đơn vượt " + caps.maxValueText() + " đ.");
        }
        OffsetDateTime today = startOfToday();
        long mine = jdbc.sql("""
                        SELECT count(*) FROM sales_order WHERE auto_created AND receiver_phone = :phone AND id <> :id
                            AND status IN ('DANG_TAO', 'DA_TAO', 'CHUA_RO') AND confirmed_at >= :today""")
                .param("phone", o.receiverPhone()).param("id", o.id()).param("today", today).query(Long.class).single();
        if (mine >= caps.perCustomerDay()) {
            out.add("Khách này đã đủ số đơn tự tạo hôm nay.");
        }
        long all = jdbc.sql("""
                        SELECT count(*) FROM sales_order WHERE auto_created AND id <> :id
                            AND status IN ('DANG_TAO', 'DA_TAO', 'CHUA_RO') AND confirmed_at >= :today""")
                .param("id", o.id()).param("today", today).query(Long.class).single();
        if (all >= caps.perDay()) {
            out.add("Đã đủ số đơn tự tạo trong ngày.");
        }
        long twins = jdbc.sql("""
                        SELECT count(*) FROM sales_order x WHERE x.receiver_phone = :phone AND x.id <> :id AND x.status <> 'HUY'
                            AND x.created_at > now() - INTERVAL '3 days' AND x.cod_amount = :cod
                            AND (SELECT coalesce(string_agg(l.product_id || ':' || l.quantity, ',' ORDER BY l.product_id, l.quantity), '')
                                 FROM sales_order_line l WHERE l.order_id = x.id)
                              = (SELECT coalesce(string_agg(l.product_id || ':' || l.quantity, ',' ORDER BY l.product_id, l.quantity), '')
                                 FROM sales_order_line l WHERE l.order_id = :id)""")
                .param("phone", o.receiverPhone()).param("id", o.id()).param("cod", o.codAmount()).query(Long.class).single();
        if (twins > 0) {
            out.add("Khách có một đơn giống hệt trong 3 ngày gần đây.");
        }
        return out;
    }

    /** Ghi kết quả một lượt tự tạo; lỗi liên tiếp thì tự dừng. */
    void recordResult(boolean success) {
        if (success) {
            settings.set(FAIL_STREAK, "0", "system");
            return;
        }
        int streak = number(FAIL_STREAK, 0) + 1;
        settings.set(FAIL_STREAK, String.valueOf(streak), "system");
        if (streak >= FAILS_TO_STOP) {
            stop("Tự dừng: J&T lỗi " + streak + " lần liên tiếp.", "system");
        }
    }

    /** Sau khi người đánh dấu một đơn tự tạo là sai. */
    void afterWrongMark(String by) {
        long wrong = jdbc.sql("SELECT count(*) FROM sales_order WHERE auto_created AND wrong_at >= :today")
                .param("today", startOfToday()).query(Long.class).single();
        if (wrong >= WRONG_PER_DAY_TO_STOP) {
            stop("Tự dừng: " + wrong + " đơn tự tạo bị đánh dấu sai trong ngày.", by);
        }
    }

    private static OffsetDateTime startOfToday() {
        return LocalDate.now(VN).atStartOfDay(VN).toOffsetDateTime();
    }

    private int number(String key, int fallback) {
        try {
            return settings.get(key).map(Integer::parseInt).orElse(fallback);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
