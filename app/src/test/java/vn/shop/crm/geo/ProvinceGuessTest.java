package vn.shop.crm.geo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.JevTestConfig;
import vn.shop.crm.customers.CustomerService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.shipping.Carrier;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Jev đoán tỉnh: chỉ gợi ý, người xác nhận mới ghi, tính lại khu vực không làm mất, địa chỉ đổi thì không áp. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0", "app.jev.daily-limit=100000"})
class ProvinceGuessTest extends AbstractPostgresTest {

    @Autowired ProvinceGuessService service;
    @Autowired CustomerService customers;
    @Autowired ImportService imports;
    @Autowired JevTestConfig.FakeDecisionClient fake;

    static final String ADDR = "Số 12 đường Lê Lợi, Xóm Mới, Xã Phú Lương, Huyện Đại Từ";

    @BeforeEach
    void setUp() {
        fake.reset();
        String csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T9,DH9,05/01/2026 09:00:00,Chi Mai,0900000009,\"" + ADDR + "\",Giao hàng thành công\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        assertThat(province()).as("quy tắc VnGeo phải bó tay với địa chỉ này").isNull();
    }

    String province() {
        return jdbc.sql("SELECT province FROM customer WHERE phone = '+84900000009'").query(String.class).optional().orElse(null);
    }

    long customerId() {
        return jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000009'").query(Long.class).single();
    }

    void jevSays(String key, double p) {
        Map<String, Double> probs = key.equals("KHONG_RO") ? Map.of(key, p) : Map.of(key, p, "KHONG_RO", 1 - p);
        fake.handler = (state, qs) -> Map.of("tinh", new DecisionClient.ChoiceAnswer(key, p, probs));
    }

    @Test
    void goiYChuaLamThayDoiKhachChoToiKhiXacNhan() {
        jevSays("thai_nguyen", 0.97);
        var r = service.run();
        assertThat(r.asked()).isEqualTo(1);
        assertThat(r.guessed()).isEqualTo(1);
        assertThat(province()).isNull();
        assertThat(service.pending()).singleElement().satisfies(g -> {
            assertThat(g.provinceCode()).isEqualTo("thai-nguyen");
            assertThat(g.tail()).isEqualTo("Xóm Mới, Xã Phú Lương, Huyện Đại Từ");
        });
        // chỉ phần đuôi đã bỏ số nhà/đường/tên/số điện thoại được gửi
        assertThat(fake.states).singleElement().satisfies(s -> {
            assertThat(s).contains("Phú Lương").doesNotContain("Lê Lợi").doesNotContain("12").doesNotContain("0900000009").doesNotContain("Chi Mai");
        });
        assertThat(service.accept(List.of(customerId()), "admin")).isEqualTo(1);
        assertThat(province()).isEqualTo("thai-nguyen");
        assertThat(service.pending()).isEmpty();
    }

    @Test
    void tinhDaXacNhanKhongBiMatKhiTinhLaiKhuVuc() {
        jevSays("thai_nguyen", 0.97);
        service.run();
        service.accept(List.of(customerId()), "admin");
        customers.refreshProvinces(true);
        assertThat(province()).isEqualTo("thai-nguyen");
        // và cả khi tính lại cả khách từ đơn (đường nhập đơn)
        customers.recalculate(List.of("+84900000009"));
        assertThat(province()).isEqualTo("thai-nguyen");
    }

    @Test
    void diaChiDoiThiGoiYCuKhongApDung() {
        jevSays("thai_nguyen", 0.97);
        service.run();
        jdbc.sql("UPDATE customer SET address = 'Xã Khác, Huyện Khác' WHERE phone = '+84900000009'").update();
        assertThat(service.pending()).isEmpty();
        assertThat(service.accept(List.of(customerId()), "admin")).isZero();
        assertThat(province()).isNull();
    }

    @Test
    void khongChacHoacKhongRoThiKhongGoiY() {
        jevSays("thai_nguyen", 0.7);
        assertThat(service.run().guessed()).isZero();
        jevSays("KHONG_RO", 0.99);
        assertThat(service.run().guessed()).isZero();
        assertThat(service.pending()).isEmpty();
        assertThat(province()).isNull();
    }

    @Test
    void boGoiYThiKhongHoiLaiChoDungDiaChiDo() {
        jevSays("thai_nguyen", 0.97);
        service.run();
        assertThat(service.reject(List.of(customerId()), "admin")).isEqualTo(1);
        fake.states.clear();
        assertThat(service.run().asked()).isZero();
        assertThat(fake.states).isEmpty();
        assertThat(province()).isNull();
    }

    @Test
    void quyTacDoanDuocThiAiKhongGhiDe() {
        jevSays("thai_nguyen", 0.97);
        service.run();
        jdbc.sql("UPDATE customer SET province = 'ha-noi' WHERE phone = '+84900000009'").update();
        assertThat(service.accept(List.of(customerId()), "admin")).isZero();
        assertThat(province()).isEqualTo("ha-noi");
    }

    @Test
    void khachBiXoaThiDongGoiYXoaTheo() {
        jevSays("thai_nguyen", 0.97);
        service.run();
        jdbc.sql("DELETE FROM customer WHERE phone = '+84900000009'").update();
        assertThat(jdbc.sql("SELECT count(*) FROM province_guess").query(Long.class).single()).isZero();
    }
}
