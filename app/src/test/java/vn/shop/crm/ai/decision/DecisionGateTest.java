package vn.shop.crm.ai.decision;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Cửa hỏi Jev: tắt thì không gọi, hết trần ngày thì dừng, lỗi liên tiếp thì ngắt rồi nghỉ, luôn che số điện thoại. */
class DecisionGateTest {

    private static final Map<String, Question> Q = Map.of("a", new Question.Noul("câu hỏi"));
    private static final Map<String, Answer> A = Map.of("a", new Answer.Noul(0.5));

    private static JevProperties props(boolean enabled, int limit) {
        return new JevProperties(enabled, "khoa", "jev-1.14.0", "https://api.typesafe.ai", limit, 10);
    }

    private static Clock fixed(String iso) {
        return Clock.fixed(Instant.parse(iso), ZoneOffset.UTC);
    }

    /** Đồng hồ chỉnh tay được. */
    private static final class Mutable extends Clock {
        Instant now;

        Mutable(String iso) {
            now = Instant.parse(iso);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void tatThiKhongGoi() {
        AtomicInteger calls = new AtomicInteger();
        DecisionGate gate = new DecisionGate((s, q) -> {
            calls.incrementAndGet();
            return A;
        }, props(false, 10), Clock.systemUTC());
        assertThat(gate.decide("x", Q)).isEmpty();
        assertThat(calls).hasValue(0);
        assertThat(gate.status().callsToday()).isZero();
    }

    @Test
    void dungTranLuotMoiNgayVaNgayMoiDemLai() {
        AtomicInteger calls = new AtomicInteger();
        Mutable clock = new Mutable("2026-12-09T05:00:00Z");
        DecisionGate gate = new DecisionGate((s, q) -> {
            calls.incrementAndGet();
            return A;
        }, props(true, 2), clock);
        assertThat(gate.decide("x", Q)).isPresent();
        assertThat(gate.decide("x", Q)).isPresent();
        assertThat(gate.decide("x", Q)).isEmpty();
        assertThat(calls).hasValue(2);
        assertThat(gate.status().callsToday()).isEqualTo(2);
        clock.now = Instant.parse("2026-12-10T05:00:00Z");
        assertThat(gate.decide("x", Q)).isPresent();
    }

    @Test
    void loiLienTiepThiNgatRoiNghiRoiGoiLai() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger fail = new AtomicInteger(DecisionGate.TRIP_AFTER);
        Mutable clock = new Mutable("2026-12-09T05:00:00Z");
        DecisionGate gate = new DecisionGate((s, q) -> {
            calls.incrementAndGet();
            if (fail.getAndDecrement() > 0) {
                throw new DecisionClient.DecisionUnavailableException("lỗi");
            }
            return A;
        }, props(true, 100), clock);
        for (int i = 0; i < DecisionGate.TRIP_AFTER; i++) {
            assertThat(gate.decide("x", Q)).isEmpty();
        }
        assertThat(gate.status().paused()).isTrue();
        assertThat(gate.decide("x", Q)).isEmpty();
        assertThat(calls).hasValue(DecisionGate.TRIP_AFTER);
        clock.now = clock.now.plus(DecisionGate.PAUSE).plusSeconds(1);
        assertThat(gate.decide("x", Q)).isPresent();
    }

    @Test
    void loiLaThanhKhongCoCauTraLoi() {
        DecisionGate gate = new DecisionGate((s, q) -> {
            throw new IllegalStateException("bất ngờ");
        }, props(true, 100), fixed("2026-12-09T05:00:00Z"));
        assertThat(gate.decide("x", Q)).isEmpty();
    }

    @Test
    void luonCheSoDienThoaiTruocKhiGui() {
        AtomicReference<String> sent = new AtomicReference<>();
        DecisionGate gate = new DecisionGate((s, q) -> {
            sent.set(s);
            return A;
        }, props(true, 100), fixed("2026-12-09T05:00:00Z"));
        gate.decide("gọi 0912345678 hoặc a@b.vn nhé", Q);
        assertThat(sent.get()).doesNotContain("0912345678").doesNotContain("a@b.vn");
    }
}
