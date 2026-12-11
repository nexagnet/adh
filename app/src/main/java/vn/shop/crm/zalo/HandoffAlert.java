package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.shop.crm.common.AppSettings;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Báo ra ngoài khi có việc MỚI cần người thật ở phần tin riêng, để không phải mở trang quản trị mới biết. Dùng chung kênh
 * {@code APP_ALERT_WEBHOOK_URL} với cảnh báo sức khỏe Zalo; chưa đặt kênh thì không làm gì. Tin báo chỉ có SỐ LƯỢNG: không tên,
 * số điện thoại, mã Zalo hay chữ khách. Không gửi gì cho khách và không đụng cầu nối.
 *
 * <p>Mỗi việc báo một lần: nhớ các việc đã báo (loại và mã dòng) ở {@code app_setting}; gửi hỏng thì giữ nguyên để lần sau báo lại.
 * Chỉ báo từ {@link #FROM} đến {@link #UNTIL} giờ Việt Nam, việc đến ban đêm được báo vào đầu giờ sáng.
 */
@Component
public class HandoffAlert {

    static final String SEEN = "alert.handoff.seen";
    static final LocalTime FROM = LocalTime.of(7, 0);
    static final LocalTime UNTIL = LocalTime.of(22, 0);
    /** Hai tin báo cách nhau ít nhất chừng này; cộng nhịp kiểm một phút vẫn dưới 5 phút. */
    static final Duration MIN_GAP = Duration.ofMinutes(3);
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Logger log = LoggerFactory.getLogger(HandoffAlert.class);

    private final JdbcClient jdbc;
    private final AppSettings settings;
    private final ZaloInboundStore inbound;
    private final vn.shop.crm.inbox.SafetyWatch safety;
    private final Supplier<ZaloHealthNotifier> notifier;
    private final Clock clock;
    private Instant lastSent = Instant.EPOCH;

    @Autowired
    public HandoffAlert(JdbcClient jdbc, AppSettings settings, ZaloInboundStore inbound, vn.shop.crm.inbox.SafetyWatch safety,
                        ObjectProvider<ZaloHealthNotifier> notifier, Clock clock) {
        this(jdbc, settings, inbound, safety, (Supplier<ZaloHealthNotifier>) notifier::getIfAvailable, clock);
    }

    HandoffAlert(JdbcClient jdbc, AppSettings settings, ZaloInboundStore inbound, vn.shop.crm.inbox.SafetyWatch safety,
                 Supplier<ZaloHealthNotifier> notifier, Clock clock) {
        this.safety = safety;
        this.jdbc = jdbc;
        this.settings = settings;
        this.inbound = inbound;
        this.notifier = notifier;
        this.clock = clock;
    }

    /** Đã đặt kênh nhận báo chưa, để trang "Việc cần người thật" nói đúng. */
    public boolean on() {
        return notifier.get() != null;
    }

    @Scheduled(initialDelayString = "${app.alert.handoff-initial-delay-millis:60000}",
            fixedDelayString = "${app.alert.handoff-check-millis:60000}")
    public void tick() {
        try {
            check();
        } catch (RuntimeException e) {
            log.warn("Không kiểm được việc cần báo: {}", e.getClass().getSimpleName());
        }
    }

    private synchronized void check() {
        ZaloHealthNotifier n = notifier.get();
        if (n == null) {
            return;
        }
        List<String> open = openWork();
        String stored = settings.get(SEEN).orElse("");
        Set<String> seen = Set.copyOf(Arrays.asList(stored.split(",")));
        long fresh = open.stream().filter(k -> !seen.contains(k)).count();
        long freshSafety = open.stream().filter(k -> k.startsWith("A") && !seen.contains(k)).count();
        Instant now = clock.instant();
        if (freshSafety > 0) {
            // Cảnh báo an toàn pin (nóng, phồng, khét) báo cả ban đêm, không chờ 07:00. Việc thường (nếu có) báo ở lần kiểm sau.
            if (Duration.between(lastSent, now).compareTo(MIN_GAP) < 0) {
                return;
            }
            if (!n.send("Adh KHẨN: có " + freshSafety + " tin khách có thể nhắc nguy cơ an toàn của pin (nóng, phồng, khét...). "
                    + "Mở Adh xem ngay ở Tổng quan hoặc trang \"Việc cần người thật xử lý\".")) {
                return;
            }
            lastSent = now;
            Set<String> told = new java.util.LinkedHashSet<>(seen);
            open.stream().filter(k -> k.startsWith("A")).forEach(told::add);
            String partial = open.stream().filter(told::contains).collect(java.util.stream.Collectors.joining(","));
            if (!partial.equals(stored)) {
                settings.set(SEEN, partial, "system");
            }
            return;
        }
        if (fresh > 0) {
            LocalTime vn = now.atZone(VN).toLocalTime();
            if (vn.isBefore(FROM) || !vn.isBefore(UNTIL) || Duration.between(lastSent, now).compareTo(MIN_GAP) < 0) {
                return;
            }
            if (!n.send("Adh: có " + fresh + " việc mới cần người thật (đang chờ " + open.size()
                    + " việc). Mở trang \"Việc cần người thật xử lý\" trong Adh.")) {
                return;
            }
            lastSent = now;
        }
        // Tới đây mọi việc đang mở đều đã báo; việc đã đóng được bỏ khỏi danh sách nhớ.
        String value = String.join(",", open);
        if (!value.equals(stored)) {
            settings.set(SEEN, value, "system");
        }
    }

    /** Mọi việc tin riêng đang chờ người, của mọi tài khoản. Mỗi phần tử là loại và mã, không có dữ liệu khách. */
    private List<String> openWork() {
        List<String> keys = new ArrayList<>(jdbc.sql("""
                        SELECT 'R' || id FROM reply_draft WHERE state = 'HANDOFF'
                        UNION ALL SELECT 'W' || id FROM warranty_case WHERE state = 'OPEN'
                        UNION ALL SELECT 'H' || id FROM refusal_review WHERE state = 'HELD'
                        UNION ALL SELECT 'C' || id FROM comeback WHERE state = 'TASK'
                        ORDER BY 1""")
                .query(String.class).list());
        safety.openIds().forEach(id -> keys.add("A" + id));
        inbound.stuck().forEach(s -> keys.add("S" + s.customerId()));
        return keys;
    }
}
