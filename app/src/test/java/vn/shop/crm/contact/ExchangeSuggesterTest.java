package vn.shop.crm.contact;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.JevTestConfig;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Gợi ý dấu hiệu đơn đổi: chỉ gửi từng từ đơn lẻ, bỏ từ quá chung, chỉ nhận khi AI rất chắc, và chưa lưu gì cho tới khi người tick. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0"})
class ExchangeSuggesterTest extends AbstractPostgresTest {

    @Autowired ImportService imports;
    @Autowired ExchangeSuggester suggester;
    @Autowired ExchangeMarkers markers;
    @Autowired JevTestConfig.FakeDecisionClient fake;

    @BeforeEach
    void setUp() {
        fake.reset();
        StringBuilder csv = new StringBuilder("Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n");
        for (int i = 1; i <= 12; i++) {
            boolean doi = i > 10;
            csv.append("T").append(i).append(",").append(doi ? "DOI" : "DH").append(i).append(",05/01/2026 09:00:00,Chi Mai,09000000")
                    .append(String.format("%02d", i)).append(",1 Duong A Xa B Cần Thơ,Giao thành công,")
                    .append(doi ? "Áo điều hòa đổi size" : "Áo điều hòa").append("\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        // AI nói "có" với mọi từ khóa chứa doi/đổi, "không" với phần còn lại
        fake.handler = (state, qs) -> qs.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                e -> (DecisionClient.Answer) new DecisionClient.NoulAnswer(JevTestConfig.text(e.getValue()).contains("«doi»") || JevTestConfig.text(e.getValue()).contains("«đổi»") ? 0.97 : 0.05)));
    }

    @Test
    void goiYTuDoiVaBoTuQuaChungVaChiGuiTungTu() {
        List<ExchangeSuggester.Candidate> found = suggester.suggest();
        assertThat(found).extracting(c -> c.source() + ":" + c.word())
                .containsExactlyInAnyOrder("ORDER_REF:doi", "GOODS:đổi");
        assertThat(found).allSatisfy(c -> {
            assertThat(c.shipments()).isEqualTo(2);
            assertThat(c.customers()).isGreaterThanOrEqualTo(1);
            assertThat(c.probability()).isGreaterThanOrEqualTo(ExchangeSuggester.MIN);
        });
        // từ quá chung không bao giờ được hỏi: "dh" nằm trong 10/12 đơn
        assertThat(String.join("\n", fake.states)).doesNotContain("0900").doesNotContain("Cần Thơ").doesNotContain("Chi Mai");
        assertThat(fake.states).isNotEmpty();
        // gợi ý chưa lưu gì
        assertThat(markers.get().isEmpty()).isTrue();
    }

    @Test
    void duoiNguongThiKhongGoiY() {
        fake.handler = (state, qs) -> qs.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> (DecisionClient.Answer) new DecisionClient.NoulAnswer(0.85)));
        assertThat(suggester.suggest()).isEmpty();
    }

    @Test
    void duLieuItThiKhongHoi() {
        jdbc.sql("DELETE FROM shipment WHERE tracking_no NOT IN ('T1','T2','T11')").update();
        fake.states.clear();
        assertThat(suggester.suggest()).isEmpty();
        assertThat(fake.states).isEmpty();
    }

    @Test
    void apDungChiThemVaoTuDangCo() {
        markers.save("", "tặng", "", "t");
        suggester.apply(Map.of(ExchangeSuggester.Source.ORDER_REF, List.of("doi"), ExchangeSuggester.Source.GOODS, List.of("đổi", "tặng")), markers, "t");
        var m = markers.get();
        assertThat(m.orderRef()).containsExactly("doi");
        assertThat(m.goods()).containsExactly("tặng", "đổi");
        assertThat(m.status()).isEmpty();
    }

    @Test
    void tatThiKhongGoi() {
        fake.states.clear();
        // Jev tắt được kiểm ở StatusSuggesterTest; ở đây kiểm riêng từ ngữ chỉ gồm chữ cái
        assertThat(ExchangeSuggester.words("DOI123 gửi-lại 0912345678 a")).containsExactly("doi", "gửi", "lại");
    }
}
