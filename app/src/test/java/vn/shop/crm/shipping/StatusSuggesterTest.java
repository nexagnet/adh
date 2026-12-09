package vn.shop.crm.shipping;

import org.junit.jupiter.api.Test;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.JevProperties;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Gợi ý nghĩa trạng thái lạ: chỉ nhận khi đủ chắc, "giao thành công" bị chặn thêm bằng chữ, và chỉ gửi chữ trạng thái của hãng. */
class StatusSuggesterTest extends vn.shop.crm.AbstractPostgresTest {

    private static DecisionClient.ChoiceAnswer pick(String choice, double p) {
        return new DecisionClient.ChoiceAnswer(choice, p, choice.equals("KHONG_RO") ? Map.of(choice, p) : Map.of(choice, p, "KHONG_RO", 1 - p));
    }

    private StatusSuggester suggester(java.util.function.Function<String, DecisionClient.Answer> reply, AtomicReference<String> seen, boolean on) {
        DecisionGate gate = new DecisionGate((state, qs) -> {
            if (seen != null) {
                seen.set(state);
            }
            return new DecisionClient.Answers(Map.of("nghia", reply.apply(state)), "m");
        }, new JevProperties(on, "k", "jev-1.14.0", "", 100, 5, "OFF", 0.9, 0.9), jdbc, Clock.systemUTC());
        return new StatusSuggester(gate);
    }

    @Test
    void phuongAnDuChacDuocNhanKhongRoVaDuoiNguongBiBo() {
        assertThat(StatusSuggester.accept("Đang chuyển hoàn", pick("RETURNING", 0.85))).get()
                .extracting(StatusSuggester.Suggestion::status).isEqualTo(CanonicalStatus.RETURNING);
        assertThat(StatusSuggester.accept("Đang chuyển hoàn", pick("RETURNING", 0.7))).isEmpty();
        assertThat(StatusSuggester.accept("Ghi chú nội bộ", pick("KHONG_RO", 0.99))).isEmpty();
    }

    @Test
    void giaoThanhCongCanXacSuatCaoVaChuChungMinhVaKhongPhuDinh() {
        assertThat(StatusSuggester.accept("Giao hàng thành công", pick("DELIVERED", 0.95))).isPresent();
        assertThat(StatusSuggester.accept("Kí nhận CPN", pick("DELIVERED", 0.95))).isPresent();
        // xác suất chưa đủ cao cho DELIVERED
        assertThat(StatusSuggester.accept("Giao hàng thành công", pick("DELIVERED", 0.85))).isEmpty();
        // phủ định bị đọc sát chữ: Jev nói DELIVERED nhưng chữ có "không"
        assertThat(StatusSuggester.accept("Giao hàng không thành công", pick("DELIVERED", 0.99))).isEmpty();
        assertThat(StatusSuggester.accept("Giao thất bại, hoàn hàng", pick("DELIVERED", 0.99))).isEmpty();
        // không có chữ chứng minh giao xong
        assertThat(StatusSuggester.accept("Đã đến kho Hà Nội", pick("DELIVERED", 0.99))).isEmpty();
        // chặn chỉ áp cho DELIVERED: các nghĩa khác không bị ảnh hưởng
        assertThat(StatusSuggester.accept("Giao hàng không thành công", pick("IN_TRANSIT", 0.9))).isPresent();
    }

    @Test
    void chiGuiChuTrangThaiVaTenHangKhongCoSoDienThoai() {
        AtomicReference<String> seen = new AtomicReference<>();
        StatusSuggester s = suggester(st -> pick("RETURNING", 0.9), seen, true);
        Optional<StatusSuggester.Suggestion> r = s.one(Carrier.JT_EXPRESS, "Đang chuyển hoàn, gọi 0912345678");
        assertThat(r).isPresent();
        assertThat(seen.get()).contains("J&T Express").contains("Đang chuyển hoàn").doesNotContain("0912345678");
    }

    @Test
    void tatThiKhongCoGoiYVaKhongGoi() {
        AtomicReference<String> seen = new AtomicReference<>();
        StatusSuggester s = suggester(st -> pick("RETURNING", 0.9), seen, false);
        assertThat(s.available()).isFalse();
        var rows = List.of(new StatusMappingService.UnmappedRow(Carrier.JT_EXPRESS, "dang hoan", "Đang hoàn", 3));
        assertThat(s.suggest(rows)).isEmpty();
        assertThat(seen.get()).isNull();
    }

    @Test
    void goiYTheoKhoaHangVaTrangThai() {
        StatusSuggester s = suggester(st -> st.contains("hoàn") ? pick("RETURNING", 0.9) : pick("KHONG_RO", 0.9), null, true);
        var rows = List.of(
                new StatusMappingService.UnmappedRow(Carrier.JT_EXPRESS, "dang hoan", "Đang hoàn", 3),
                new StatusMappingService.UnmappedRow(Carrier.VIETTEL_POST, "ghi chu", "Ghi chú", 1));
        Map<String, StatusSuggester.Suggestion> out = s.suggest(rows);
        assertThat(out).containsOnlyKeys(StatusSuggester.key(Carrier.JT_EXPRESS, "dang hoan"));
        assertThat(out.get("JT_EXPRESS|dang hoan").status()).isEqualTo(CanonicalStatus.RETURNING);
    }

    @Test
    void cauHoiCoDayDuPhuongAnVaKhongRo() {
        AtomicReference<Map<String, DecisionClient.Question>> asked = new AtomicReference<>();
        DecisionGate gate = new DecisionGate((state, qs) -> {
            asked.set(qs);
            return new DecisionClient.Answers(Map.of("nghia", pick("KHONG_RO", 1)), "m");
        }, new JevProperties(true, "k", "jev-1.14.0", "", 100, 5, "OFF", 0.9, 0.9), jdbc, Clock.systemUTC());
        new StatusSuggester(gate).one(Carrier.JT_EXPRESS, "Đang hoàn");
        DecisionClient.Choice q = (DecisionClient.Choice) asked.get().get("nghia");
        assertThat(q.options()).containsKeys("CREATED", "IN_TRANSIT", "DELIVERED", "CANCELLED", "RETURNING", "RETURNED", "KHONG_RO")
                .doesNotContainKey("UNKNOWN");
    }
}
