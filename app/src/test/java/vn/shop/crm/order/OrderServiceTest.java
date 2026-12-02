package vn.shop.crm.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.PrivacyService;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class OrderServiceTest extends AbstractPostgresTest {

    private static final String PHONE = "0912345678";

    @Autowired
    OrderService orders;
    @Autowired
    ProductService products;
    @Autowired
    PrivacyService privacy;

    long ao;
    long pin;

    @BeforeEach
    void seed() {
        ao = products.create("Áo điều hòa", "L", "250000", "225000", 400, "admin");
        pin = products.create("Pin", "", "100000", null, 200, "admin");
    }

    private long customer(String name, String address) {
        return jdbc.sql("""
                        INSERT INTO customer (phone, name, address, segment, successful_purchases)
                        VALUES ('+84912345678', :n, :a, 'ONE_TIME', 1) RETURNING id""")
                .param("n", name).param("a", address).query(Long.class).single();
    }

    private long draft(String name, String address, OrderService.Item... items) {
        return orders.create(new OrderService.NewOrder("WEB", PHONE, name, address, List.of(items), "", null, null, "admin"));
    }

    @Test
    void giaTongTienVaCanNangDoMaTinhTuBangGia() {
        long id = draft("Bác Lan", "số 5 phường Ba Đình, Hà Nội", new OrderService.Item(ao, 2), new OrderService.Item(pin, 1));
        Order o = orders.find(id).orElseThrow();
        assertThat(o.status()).isEqualTo(OrderStatus.NHAP);
        assertThat(o.goodsValue()).isEqualTo(600_000);
        assertThat(o.codAmount()).isEqualTo(600_000);
        assertThat(o.weightGram()).isEqualTo(1_000);
        assertThat(o.inGroup()).isFalse();
        assertThat(o.receiverPhone()).isEqualTo("+84912345678");
        assertThat(o.provinceCode()).isEqualTo("01");
        assertThat(o.wardCode()).isEqualTo("00004");
        assertThat(o.jtRef()).matches("ADH" + id + "T\\d+");
        assertThat(orders.problems(o)).isEmpty();
    }

    @Test
    void diaChiMoHoThiKhongTuChonXaVaBaoThieu() {
        long id = draft("Bác Lan", "Ba Đình, Cầu Giấy, Hà Nội", new OrderService.Item(ao, 1));
        Order o = orders.find(id).orElseThrow();
        assertThat(o.provinceCode()).isEqualTo("01");
        assertThat(o.wardCode()).isNull();
        assertThat(orders.problems(o)).contains("Chưa chọn xã, phường.");
    }

    @Test
    void khachCuLayTenVaDiaChiLanTruoc() {
        customer("Bác Hùng", "phường Phú Lợi, Bình Dương");
        long id = draft("", "", new OrderService.Item(ao, 1));
        Order o = orders.find(id).orElseThrow();
        assertThat(o.receiverName()).isEqualTo("Bác Hùng");
        assertThat(o.addressLine()).isEqualTo("phường Phú Lợi, Bình Dương");
        assertThat(o.provinceCode()).isEqualTo("79");
        assertThat(o.wardCode()).isEqualTo("25750");
        assertThat(o.customerId()).isNotNull();
    }

    @Test
    void tuChoiSoSaiSoLuongSaiHangHetVaGiaTriQuaTran() {
        assertThatThrownBy(() -> orders.create(new OrderService.NewOrder("WEB", "123", "a", "b", List.of(), "", null, null, "admin")))
                .isInstanceOf(ImportException.class).hasMessageContaining("Số điện thoại");
        assertThatThrownBy(() -> draft("a", "b", new OrderService.Item(ao, 100))).hasMessageContaining("Số lượng");
        assertThatThrownBy(() -> draft("a", "b", new OrderService.Item(999, 1))).hasMessageContaining("không còn trong bảng giá");
        products.setInStock(pin, false, "admin");
        assertThatThrownBy(() -> draft("a", "b", new OrderService.Item(pin, 1))).hasMessageContaining("hết hàng");
        long dat = products.create("Đắt", "", "30000000", null, 100, "admin");
        assertThatThrownBy(() -> draft("a", "b", new OrderService.Item(dat, 2))).hasMessageContaining("vượt");
        assertThat(orders.list(null, 10)).isEmpty();
    }

    @Test
    void doiGiaHoacHetHangSauKhiLapNhapThiBaoTruocKhiGui() {
        long id = draft("Bác Lan", "phường Ba Đình, Hà Nội", new OrderService.Item(ao, 1));
        products.update(ao, "Áo điều hòa", "L", "300000", "270000", 400, "admin");
        assertThat(orders.problems(orders.find(id).orElseThrow())).anyMatch(s -> s.contains("đã đổi"));
        orders.replaceItems(id, List.of(new OrderService.Item(ao, 1)));
        assertThat(orders.find(id).orElseThrow().codAmount()).isEqualTo(300_000);
        assertThat(orders.problems(orders.find(id).orElseThrow())).isEmpty();
        products.setInStock(ao, false, "admin");
        assertThat(orders.problems(orders.find(id).orElseThrow())).anyMatch(s -> s.contains("hết hàng"));
    }

    @Test
    void doiTinhThiBoXaCuVaHuyNhapKhongSuaDuocNua() {
        long id = draft("Bác Lan", "phường Ba Đình, Hà Nội", new OrderService.Item(ao, 1));
        orders.updateReceiver(id, "Bác Lan", PHONE, "số 1", "40", "00004", "");
        Order o = orders.find(id).orElseThrow();
        assertThat(o.provinceCode()).isEqualTo("40");
        assertThat(o.wardCode()).isNull();
        orders.cancelDraft(id);
        assertThat(orders.find(id).orElseThrow().status()).isEqualTo(OrderStatus.HUY);
        assertThatThrownBy(() -> orders.replaceItems(id, List.of())).hasMessageContaining("không sửa được");
        assertThatThrownBy(() -> orders.updateReceiver(id, "x", PHONE, "y", "01", null, "")).hasMessageContaining("không sửa được");
    }

    @Test
    void xoaDuLieuKhachXoaCaDonBanVaXuatDuLieuCoDonBan() {
        long customer = customer("Bác Hùng", "phường Phú Lợi, Bình Dương");
        draft("", "", new OrderService.Item(ao, 1));
        String csv = new String(privacy.exportCustomer(customer, LocalDate.now()), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("ĐƠN BÁN").contains("ADH");
        privacy.erase(customer, LocalDate.now(), "khách yêu cầu");
        assertThat(jdbc.sql("SELECT count(*) FROM sales_order").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM sales_order_line").query(Long.class).single()).isZero();
    }
}
