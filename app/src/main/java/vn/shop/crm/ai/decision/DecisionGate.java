package vn.shop.crm.ai.decision;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;

/**
 * Cửa duy nhất để hỏi Jev: công tắc, trần lượt mỗi ngày (giờ Việt Nam) và cầu dao (lỗi liên tiếp thì nghỉ), rồi mới gọi.
 * Mọi lỗi đều thành "không có đáp án": Jev hỏng không được làm hỏng luồng chính. Chỉ đếm lượt, không lưu nội dung; nội dung không vào log.
 */
@Service
public class DecisionGate {

    private static final Logger log = LoggerFactory.getLogger(DecisionGate.class);
    static final int TRIP_AFTER = 5;
    static final Duration PAUSE = Duration.ofMinutes(15);
    static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    public record Status(boolean enabled, int callsToday, int dailyLimit, int failuresToday, boolean paused) {
    }

    private final DecisionClient client;
    private final JevProperties props;
    private final JdbcClient jdbc;
    private final Clock clock;
    private int consecutiveFailures;
    private Instant pausedUntil = Instant.EPOCH;

    public DecisionGate(DecisionClient client, JevProperties props, JdbcClient jdbc, Clock clock) {
        this.client = client;
        this.props = props;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public boolean enabled() {
        return props.enabled();
    }

    public String model() {
        return props.resolvedModel();
    }

    /** Hỏi Jev. Rỗng nếu Jev tắt, hết trần ngày, đang nghỉ do lỗi, hoặc gọi lỗi. {@code state} phải là văn bản đã che. */
    public Optional<DecisionClient.Answers> ask(String state, Map<String, DecisionClient.Question> questions) {
        if (!props.enabled() || isPaused()) {
            return Optional.empty();
        }
        if (!acquire()) {
            log.info("Jev đã hết trần {} lượt hôm nay", props.dailyLimit());
            return Optional.empty();
        }
        try {
            DecisionClient.Answers a = client.decide(state, questions);
            synchronized (this) {
                consecutiveFailures = 0;
            }
            return Optional.of(a);
        } catch (DecisionClient.DecisionUnavailableException e) {
            fail();
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Jev lỗi lạ: {}", e.getClass().getSimpleName());
            fail();
            return Optional.empty();
        }
    }

    /** Kết quả hỏi kèm ảnh: có {@code answers} hoặc có {@code error} để hiện ra cho người dùng. */
    public record ImageReply(DecisionClient.Answers answers, int inputTokens, String error) {
    }

    /** Hỏi Jev kèm một ảnh sản phẩm. Vẫn tính vào trần lượt ngày; lỗi ảnh không làm Jev nghỉ việc đọc tin khách. */
    public ImageReply askImage(String state, Map<String, DecisionClient.Question> questions, DecisionClient.Image image) {
        if (!props.enabled()) {
            return new ImageReply(null, 0, "Jev đang tắt");
        }
        if (!acquire()) {
            return new ImageReply(null, 0, "Jev đã hết trần lượt hôm nay");
        }
        try {
            DecisionClient.Seen seen = client.decideImage(state, questions, image);
            return new ImageReply(seen.answers(), seen.inputTokens(), null);
        } catch (DecisionClient.DecisionUnavailableException e) {
            return new ImageReply(null, 0, e.getMessage());
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE));
    }

    /** Giữ chỗ một lượt; false nếu hôm nay đã hết trần. Nguyên tử. */
    private boolean acquire() {
        if (props.dailyLimit() <= 0) {
            return false;
        }
        return jdbc.sql("""
                        INSERT INTO jev_usage (day, calls) VALUES (:d, 1)
                        ON CONFLICT (day) DO UPDATE SET calls = jev_usage.calls + 1 WHERE jev_usage.calls < :limit""")
                .param("d", today()).param("limit", props.dailyLimit()).update() == 1;
    }

    private void fail() {
        try {
            jdbc.sql("""
                            INSERT INTO jev_usage (day, calls, failures) VALUES (:d, 0, 1)
                            ON CONFLICT (day) DO UPDATE SET failures = jev_usage.failures + 1""")
                    .param("d", today()).update();
        } catch (RuntimeException e) {
            log.warn("Không ghi được số lỗi Jev: {}", e.getClass().getSimpleName());
        }
        synchronized (this) {
            if (++consecutiveFailures >= TRIP_AFTER) {
                pausedUntil = clock.instant().plus(PAUSE);
                consecutiveFailures = 0;
                log.warn("Jev lỗi {} lần liên tiếp: nghỉ {} phút", TRIP_AFTER, PAUSE.toMinutes());
            }
        }
    }

    private synchronized boolean isPaused() {
        return clock.instant().isBefore(pausedUntil);
    }

    public Status status() {
        int calls = jdbc.sql("SELECT coalesce(max(calls), 0) FROM jev_usage WHERE day = :d").param("d", today()).query(Integer.class).single();
        int failures = jdbc.sql("SELECT coalesce(max(failures), 0) FROM jev_usage WHERE day = :d").param("d", today()).query(Integer.class).single();
        return new Status(props.enabled(), calls, props.dailyLimit(), failures, isPaused());
    }
}
