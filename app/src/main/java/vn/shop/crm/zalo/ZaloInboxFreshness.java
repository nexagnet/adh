package vn.shop.crm.zalo;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chốt "việc đọc còn mới" (ADR-0003 mục 5.2). Chốt "khách còn tin chưa xử lý" không thấy được tin còn nằm ở cầu nối, nên khi việc đọc tin
 * được bật, việc hướng tới khách chỉ chạy nếu lần kéo tin thành công gần nhất của tài khoản đó không quá {@link #MAX_AGE}. Tin 1 không áp
 * dụng (người chưa nhận Tin 1 thì cầu nối không giữ tin). Quá hạn thì chỉ hoãn: không ngắt cầu dao, không tính hạn mức.
 *
 * <p>Chỉ nhớ trong bộ nhớ: khởi động lại mà chưa kéo được thì chưa gửi. Việc đọc tắt ở cấu hình thì chốt này không làm gì.
 */
@Component
public class ZaloInboxFreshness {

    static final Duration MAX_AGE = Duration.ofSeconds(60);

    private final boolean reading;
    private final Clock clock;
    private final Map<Long, Instant> lastPull = new ConcurrentHashMap<>();

    public ZaloInboxFreshness(ZaloInboxProperties props, Clock clock) {
        this.reading = props.enabled();
        this.clock = clock;
    }

    /** Lần kéo bắt đầu lúc {@code startedAt} đã lấy và LƯU XONG mọi tin của tài khoản đang xét. */
    void pulled(Instant startedAt) {
        lastPull.put(ZaloAccountContext.current(), startedAt);
    }

    /** Tài khoản đang xét có đang mù tin mới không. */
    public boolean stale() {
        if (!reading) {
            return false;
        }
        Instant at = lastPull.get(ZaloAccountContext.current());
        return at == null || clock.instant().isAfter(at.plus(MAX_AGE));
    }

    /** Cho test (bean dùng chung giữa các bài, đồng hồ giả bị đặt lại): quên mọi lần kéo. */
    void forget() {
        lastPull.clear();
    }
}
