package vn.shop.crm.ai.decision;

import org.junit.jupiter.api.Test;
import vn.shop.crm.AbstractPostgresTest;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Cửa hỏi Jev: tắt thì không gọi, hết trần ngày thì dừng, lỗi liên tiếp thì ngắt rồi nghỉ mười lăm phút. */
class DecisionGateTest extends AbstractPostgresTest {

    private static JevProperties props(boolean enabled, int limit) {
        return new JevProperties(enabled, "khoa", "jev-1.14.0", "https://api.typesafe.ai", limit, 5, "SHADOW", 0.9, 0.9);
    }

    private static final Map<String, DecisionClient.Question> Q = Map.of("a", new DecisionClient.Noul("câu hỏi", "đúng", "sai"));
    private static final DecisionClient.Answers OK = new DecisionClient.Answers(Map.of("a", new DecisionClient.NoulAnswer(0.5)), "jev-1.14.0");

    @Test
    void tatThiKhongGoiVaKhongDem() {
        AtomicInteger calls = new AtomicInteger();
        DecisionGate gate = new DecisionGate((s, q) -> {
            calls.incrementAndGet();
            return OK;
        }, props(false, 10), jdbc, Clock.systemUTC());
        assertThat(gate.ask("s", Q)).isEmpty();
        assertThat(calls).hasValue(0);
        assertThat(gate.status().callsToday()).isZero();
    }

    @Test
    void dungTranLuotMoiNgay() {
        AtomicInteger calls = new AtomicInteger();
        DecisionGate gate = new DecisionGate((s, q) -> {
            calls.incrementAndGet();
            return OK;
        }, props(true, 2), jdbc, Clock.systemUTC());
        assertThat(gate.ask("s", Q)).isPresent();
        assertThat(gate.ask("s", Q)).isPresent();
        assertThat(gate.ask("s", Q)).isEmpty();
        assertThat(calls).hasValue(2);
        assertThat(gate.status().callsToday()).isEqualTo(2);
    }

    @Test
    void loiLienTiepNgatCauDaoRoiNghiMuoiLamPhut() {
        Instant[] now = {Instant.parse("2026-12-09T05:00:00Z")};
        Clock moving = new Clock() {
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            public Clock withZone(java.time.ZoneId z) {
                return this;
            }

            public Instant instant() {
                return now[0];
            }
        };
        AtomicInteger calls = new AtomicInteger();
        boolean[] fail = {true};
        DecisionGate gate = new DecisionGate((s, q) -> {
            calls.incrementAndGet();
            if (fail[0]) {
                throw new DecisionClient.DecisionUnavailableException("lỗi");
            }
            return OK;
        }, props(true, 100), jdbc, moving);
        for (int i = 0; i < DecisionGate.TRIP_AFTER; i++) {
            assertThat(gate.ask("s", Q)).isEmpty();
        }
        assertThat(gate.status().paused()).isTrue();
        assertThat(gate.status().failuresToday()).isEqualTo(DecisionGate.TRIP_AFTER);
        int before = calls.get();
        assertThat(gate.ask("s", Q)).isEmpty();
        assertThat(calls).hasValue(before); // đang nghỉ: không gọi
        now[0] = now[0].plus(DecisionGate.PAUSE).plusSeconds(1);
        fail[0] = false;
        assertThat(gate.ask("s", Q)).isPresent();
    }

    @Test
    void loiLaCungThanhKhongCoDapAn() {
        DecisionGate gate = new DecisionGate((s, q) -> {
            throw new IllegalStateException("lạ");
        }, props(true, 10), jdbc, Clock.systemUTC());
        assertThat(gate.ask("s", Q)).isEmpty();
    }
}
