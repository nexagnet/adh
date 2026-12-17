package vn.shop.crm.products;

import org.junit.jupiter.api.Test;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.contact.ProductGroup;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Bộ phân loại Jev trên lớp dùng chung: đổi xác suất thành nhóm, chừa lượt cho tin đến, lỗi nào cũng thành "không có đề xuất". */
class JevProductClassifierTest {

    private final DecisionGate gate = mock(DecisionGate.class);
    private final List<String> states = new ArrayList<>();
    private final List<Map<String, DecisionClient.Question>> asked = new ArrayList<>();

    private static DecisionClient.Answers answers(double ao, double pin, double other) {
        return new DecisionClient.Answers(Map.of(
                "AO_DIEU_HOA", new DecisionClient.NoulAnswer(ao),
                "PIN", new DecisionClient.NoulAnswer(pin),
                "PHU_KIEN_KHAC", new DecisionClient.NoulAnswer(other),
                "HANG_KHAC", new DecisionClient.NoulAnswer(0.01),
                "DON_DOI", new DecisionClient.NoulAnswer(0.02)), "jev-1.14.0");
    }

    private JevProductClassifier jev(boolean enabled, int calls, int limit, Optional<DecisionClient.Answers> reply) {
        when(gate.enabled()).thenReturn(enabled);
        when(gate.status()).thenReturn(new DecisionGate.Status(enabled, calls, limit, 0, false));
        when(gate.ask(anyString(), any())).thenAnswer(inv -> {
            states.add(inv.getArgument(0));
            asked.add(inv.getArgument(1));
            return reply;
        });
        return new JevProductClassifier(gate);
    }

    private static List<ProductAiClassifier.Item> one() {
        return List.of(new ProductAiClassifier.Item(7, "Áo điều hòa quạt đôi", "Size L"));
    }

    @Test
    void chiGuiTenSanPhamVaBaCauNoulRoiDoiXacSuatThanhNhom() {
        var out = jev(true, 0, 3000, Optional.of(answers(0.97, 0.02, 0.01))).classify(one());
        // chưa nạp thông tin hàng: chỉ gửi tên và phân loại
        assertThat(states).singleElement().asString().isEqualTo("Tên sản phẩm: Áo điều hòa quạt đôi\nPhân loại hàng: Size L");
        assertThat(asked.getFirst()).containsOnlyKeys("AO_DIEU_HOA", "PIN", "PHU_KIEN_KHAC", "HANG_KHAC", "DON_DOI")
                .allSatisfy((k, q) -> assertThat(q).isInstanceOf(DecisionClient.Noul.class));
        assertThat(out).isPresent();
        assertThat(out.get()).singleElement().satisfies(s -> {
            assertThat(s.id()).isEqualTo(7);
            assertThat(s.groups()).containsExactly(ProductGroup.AO_DIEU_HOA);
            assertThat(s.confidence()).isEqualTo(0.97);
        });
    }

    @Test
    void daNapThongTinHangThiGuiKemTruocSanPhamDangHoi() {
        jev(true, 0, 3000, Optional.of(answers(0.1, 0.9, 0.9)));
        new JevProductClassifier(gate, () -> "Bộ mẫu gồm pin và quạt.").classify(one());
        assertThat(states).singleElement().asString()
                .containsSubsequence("KHÔNG phải sản phẩm đang hỏi", "Bộ mẫu gồm pin và quạt.", "Sản phẩm đang hỏi:", "Áo điều hòa quạt đôi");
    }

    /** Rà soát 15/12/2026, việc 8: cùng một lượt hỏi luôn cả loại đơn (đơn đổi, gửi bù, trả hàng). */
    @Test
    void hoiLuonLoaiDonVaCauDoGopVaoDoChac() {
        var groups = Map.of(ProductGroup.AO_DIEU_HOA, 0.05, ProductGroup.PIN, 0.95, ProductGroup.PHU_KIEN_KHAC, 0.1, ProductGroup.HANG_KHAC, 0.02);
        var s = JevProductClassifier.decide(1, groups, 0.8).orElseThrow();
        assertThat(s.groups()).containsExactly(ProductGroup.PIN);
        assertThat(s.exchange()).isTrue();
        assertThat(s.confidence()).isEqualTo(0.8);
        assertThat(JevProductClassifier.decide(1, groups, 0.03).orElseThrow().exchange()).isFalse();
        assertThat(JevProductClassifier.decide(1, groups).orElseThrow().exchange()).isNull();
        var out = jev(true, 0, 3000, Optional.of(answers(0.97, 0.02, 0.01))).classify(one());
        assertThat(out.orElseThrow().getFirst().exchange()).isFalse();
    }

    @Test
    void nhieuNhomVaDoChacLaMucThapNhat() {
        var s = JevProductClassifier.decide(1, Map.of(ProductGroup.AO_DIEU_HOA, 0.9, ProductGroup.PIN, 0.7,
                ProductGroup.PHU_KIEN_KHAC, 0.05, ProductGroup.HANG_KHAC, 0.1)).orElseThrow();
        assertThat(s.groups()).containsExactlyInAnyOrder(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN);
        assertThat(s.confidence()).isEqualTo(0.7);
        // không nhóm nào từ 0,5: không đề xuất
        assertThat(JevProductClassifier.decide(1, Map.of(ProductGroup.AO_DIEU_HOA, 0.2, ProductGroup.PIN, 0.3,
                ProductGroup.PHU_KIEN_KHAC, 0.4, ProductGroup.HANG_KHAC, 0.3))).isEmpty();
    }

    @Test
    void tatHoacGateKhongTraLoiThiKhongCoDeXuat() {
        var off = jev(false, 0, 3000, Optional.of(answers(0.9, 0.1, 0.1)));
        assertThat(off.enabled()).isFalse();
        assertThat(off.classify(one())).isEmpty();
        verify(gate, never()).ask(anyString(), any());

        // gate lỗi, hết trần hay đang nghỉ cầu dao đều trả rỗng
        assertThat(jev(true, 0, 3000, Optional.empty()).classify(one())).isEmpty();
    }

    @Test
    void chuaLaiLuotChoTinDenKhiSapHetTran() {
        // còn 300 lượt trở xuống sau lô này: không gọi gì
        var j = jev(true, 2700, 3000, Optional.of(answers(0.9, 0.1, 0.1)));
        var items = new ArrayList<ProductAiClassifier.Item>();
        for (int i = 1; i <= 25; i++) {
            items.add(new ProductAiClassifier.Item(i, "sp " + i, null));
        }
        assertThat(j.classify(items)).isEmpty();
        verify(gate, never()).ask(anyString(), any());
        // còn dư thì chạy
        assertThat(jev(true, 2000, 3000, Optional.of(answers(0.9, 0.1, 0.1))).classify(items)).isPresent();
    }

    @Test
    void dangNghiCauDaoThiKhongGoi() {
        when(gate.enabled()).thenReturn(true);
        when(gate.status()).thenReturn(new DecisionGate.Status(true, 0, 3000, 5, true));
        assertThat(new JevProductClassifier(gate).classify(one())).isEmpty();
        verify(gate, never()).ask(anyString(), any());
    }
}
