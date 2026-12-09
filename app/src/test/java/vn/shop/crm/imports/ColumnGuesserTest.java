package vn.shop.crm.imports;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.JevProperties;
import vn.shop.crm.ai.decision.JevTestConfig;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Đoán cột bằng tiêu đề: chỉ chạy khi thiếu trường bắt buộc, chỉ gửi tiêu đề cột, chặn cột người gửi, chỉ nhận khi đủ chắc. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0"})
class ColumnGuesserTest extends AbstractPostgresTest {

    @Autowired ImportService imports;
    @Autowired JevTestConfig.FakeDecisionClient fake;

    private static DecisionClient.ChoiceAnswer pick(String c, double p) {
        return new DecisionClient.ChoiceAnswer(c, p, Map.of(c, p));
    }

    private ColumnGuesser guesser(java.util.function.BiFunction<String, Map<String, DecisionClient.Question>, Map<String, DecisionClient.Answer>> reply, AtomicReference<String> seen) {
        return new ColumnGuesser(new DecisionGate((state, qs) -> {
            if (seen != null) {
                seen.set(state);
            }
            return new DecisionClient.Answers(reply.apply(state, qs), "m");
        }, new JevProperties(true, "k", "jev-1.14.0", "", 100, 5, "OFF", 0.9, 0.9), jdbc, Clock.systemUTC()));
    }

    private static Map<String, DecisionClient.Answer> byTitle(Map<String, DecisionClient.Question> qs, Map<String, DecisionClient.Answer> byHeader) {
        Map<String, DecisionClient.Answer> out = new LinkedHashMap<>();
        qs.forEach((k, q) -> {
            String t = JevTestConfig.text(q);
            byHeader.forEach((h, a) -> {
                if (t.contains("«" + h + "»")) {
                    out.put(k, a);
                }
            });
            out.putIfAbsent(k, pick("KHAC", 0.99));
        });
        return out;
    }

    @Test
    void khongGoiKhiTuKhoaDaDuCotBatBuoc() {
        AtomicReference<String> seen = new AtomicReference<>();
        ColumnGuesser g = guesser((s, qs) -> Map.of(), seen);
        List<String> headers = List.of("Mã vận đơn", "SĐT người nhận", "Trạng thái");
        assertThat(g.guess(headers, FieldKey.guess(headers))).isEmpty();
        assertThat(seen.get()).isNull();
    }

    @Test
    void doanCotBatBuocTuTieuDeChiGuiTieuDe() {
        AtomicReference<String> seen = new AtomicReference<>();
        ColumnGuesser g = guesser((s, qs) -> byTitle(qs, Map.of(
                "Mã bưu gửi", pick("TRACKING_NO", 0.95), "Số liên lạc KH nhận", pick("RECEIVER_PHONE", 0.9),
                "Tình hình giao", pick("STATUS", 0.9))), seen);
        List<String> headers = List.of("Mã bưu gửi", "Số liên lạc KH nhận", "Tình hình giao", "Phí ship");
        Map<FieldKey, String> got = g.guess(headers, FieldKey.guess(headers));
        assertThat(got).containsEntry(FieldKey.TRACKING_NO, "Mã bưu gửi").containsEntry(FieldKey.RECEIVER_PHONE, "Số liên lạc KH nhận")
                .containsEntry(FieldKey.STATUS, "Tình hình giao").doesNotContainValue("Phí ship");
        assertThat(seen.get()).contains("Mã bưu gửi").contains("Phí ship");
    }

    @Test
    void duoiNguongKhongRoVaCotNguoiGuiBiBo() {
        ColumnGuesser g = guesser((s, qs) -> byTitle(qs, Map.of(
                "Mã bưu gửi", pick("TRACKING_NO", 0.8),
                "Liên lạc bên gửi", pick("RECEIVER_PHONE", 0.99),
                "Tình hình giao", pick("KHONG_RO", 0.99))), null);
        List<String> headers = List.of("Mã bưu gửi", "Liên lạc bên gửi", "Tình hình giao");
        // "bên gửi" có chữ "gui": cột người gửi, không được là SĐT người nhận
        assertThat(g.guess(headers, new EnumMap<>(FieldKey.class))).isEmpty();
    }

    @Test
    void motTruongChiMotCotLayCotChacNhat() {
        ColumnGuesser g = guesser((s, qs) -> byTitle(qs, Map.of(
                "Cột A", pick("TRACKING_NO", 0.9), "Cột B", pick("TRACKING_NO", 0.97))), null);
        Map<FieldKey, String> got = g.guess(List.of("Cột A", "Cột B"), new EnumMap<>(FieldKey.class));
        assertThat(got).containsEntry(FieldKey.TRACKING_NO, "Cột B").hasSize(1);
    }

    @Test
    void khongGhiDeTruongDaCoVaTatThiKhongGoi() {
        ColumnGuesser g = guesser((s, qs) -> byTitle(qs, Map.of("Cột A", pick("TRACKING_NO", 0.99))), null);
        Map<FieldKey, String> already = new EnumMap<>(FieldKey.class);
        already.put(FieldKey.TRACKING_NO, "Mã vận đơn");
        assertThat(g.guess(List.of("Mã vận đơn", "Cột A"), already)).doesNotContainKey(FieldKey.TRACKING_NO);
        ColumnGuesser off = new ColumnGuesser(new DecisionGate((s, q) -> new DecisionClient.Answers(Map.of(), "m"), new JevProperties(false, "k", "jev-1.14.0", "", 100, 5, "OFF", 0.9, 0.9), jdbc, Clock.systemUTC()));
        assertThat(off.guess(List.of("Cột A"), new EnumMap<>(FieldKey.class))).isEmpty();
    }

    @Test
    void duongNhapFileDienSanCotAiDoanVaDanhDau() {
        fake.reset();
        fake.handler = (s, qs) -> byTitle(qs, Map.of(
                "Mã bưu gửi", pick("TRACKING_NO", 0.96), "Số liên lạc KH nhận", pick("RECEIVER_PHONE", 0.95), "Tình hình giao", pick("STATUS", 0.93)));
        String csv = "Mã bưu gửi,Số liên lạc KH nhận,Tình hình giao\nT1,0900000001,Giao thành công\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        assertThat(view.suggested()).containsEntry(FieldKey.TRACKING_NO, "Mã bưu gửi").containsEntry(FieldKey.RECEIVER_PHONE, "Số liên lạc KH nhận")
                .containsEntry(FieldKey.STATUS, "Tình hình giao");
        assertThat(view.aiGuessed()).contains(FieldKey.TRACKING_NO, FieldKey.RECEIVER_PHONE, FieldKey.STATUS);
        // không có dòng dữ liệu nào được gửi
        assertThat(String.join("\n", fake.states)).doesNotContain("0900000001").doesNotContain("T1,");
        // file bình thường không gọi Jev
        fake.states.clear();
        String ok = "Mã vận đơn,SĐT người nhận,Trạng thái\nT2,0900000002,Giao thành công\n";
        long id2 = imports.createBatch(Carrier.VIETTEL_POST, "t2.csv", ok.getBytes(StandardCharsets.UTF_8));
        assertThat(imports.open(id2, null).aiGuessed()).isEmpty();
        assertThat(fake.states).isEmpty();
    }
}
