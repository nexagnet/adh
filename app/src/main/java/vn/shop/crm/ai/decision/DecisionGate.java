package vn.shop.crm.ai.decision;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import vn.shop.crm.bot.PiiMasker;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;

/**
 * Cửa duy nhất để hỏi mô hình quyết định: công tắc, trần lượt mỗi ngày (giờ Việt Nam) và cầu dao (lỗi liên tiếp thì nghỉ), rồi mới gọi.
 * Mọi lỗi đều thành "không có câu trả lời" để việc rơi về cách cũ; Jev hỏng không được làm hỏng luồng chính. Luôn che số điện thoại/email
 * một lần nữa trước khi gửi (nơi gọi vẫn phải tự che và không bao giờ đưa địa chỉ, tên khách, mã Zalo). Nội dung không vào log.
 * Đếm lượt nằm trong bộ nhớ: khởi động lại là đếm lại từ 0 (chi phí mỗi lượt cỡ 0,00004 USD, chấp nhận được).
 */
@Service
public class DecisionGate {

    private static final Logger log = LoggerFactory.getLogger(DecisionGate.class);
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    /** Số lần lỗi liên tiếp thì ngắt, và nghỉ bao lâu (cố định, không ngẫu nhiên). */
    static final int TRIP_AFTER = 5;
    static final Duration PAUSE = Duration.ofMinutes(15);

    public record Status(boolean enabled, int callsToday, int dailyLimit, boolean paused) {
    }

    private final DecisionClient client;
    private final JevProperties props;
    private final Clock clock;
    private LocalDate day = LocalDate.MIN;
    private int calls;
    private int consecutiveFailures;
    private Instant pausedUntil = Instant.EPOCH;

    public DecisionGate(DecisionClient client, JevProperties props, Clock clock) {
        this.client = client;
        this.props = props;
        this.clock = clock;
    }

    public boolean enabled() {
        return props.enabled();
    }

    /** Hỏi Jev. Rỗng nếu tắt, hết trần ngày, đang nghỉ do lỗi, hoặc gọi lỗi. */
    public Optional<Map<String, Answer>> decide(String state, Map<String, Question> questions) {
        if (!props.enabled() || !acquire()) {
            return Optional.empty();
        }
        try {
            Map<String, Answer> out = client.decide(PiiMasker.mask(state), questions);
            synchronized (this) {
                consecutiveFailures = 0;
            }
            return Optional.of(out);
        } catch (DecisionClient.DecisionUnavailableException e) {
            fail();
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Jev lỗi lạ: {}", e.getClass().getSimpleName());
            fail();
            return Optional.empty();
        }
    }

    /** Giữ chỗ một lượt: false nếu đang nghỉ hoặc hôm nay đã hết trần. */
    private synchronized boolean acquire() {
        if (clock.instant().isBefore(pausedUntil)) {
            return false;
        }
        LocalDate today = LocalDate.now(clock.withZone(ZONE));
        if (!today.equals(day)) {
            day = today;
            calls = 0;
        }
        if (calls >= props.dailyLimit()) {
            log.info("Jev đã hết trần {} lượt hôm nay", props.dailyLimit());
            return false;
        }
        calls++;
        return true;
    }

    private synchronized void fail() {
        if (++consecutiveFailures >= TRIP_AFTER) {
            pausedUntil = clock.instant().plus(PAUSE);
            consecutiveFailures = 0;
            log.warn("Jev lỗi {} lần liên tiếp: nghỉ {} phút", TRIP_AFTER, PAUSE.toMinutes());
        }
    }

    public synchronized Status status() {
        LocalDate today = LocalDate.now(clock.withZone(ZONE));
        return new Status(props.enabled(), today.equals(day) ? calls : 0, props.dailyLimit(),
                clock.instant().isBefore(pausedUntil));
    }
}
