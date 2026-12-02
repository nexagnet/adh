package vn.shop.crm.jt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.order.Order;
import vn.shop.crm.order.OrderService;
import vn.shop.crm.order.OrderStatus;
import vn.shop.crm.order.ProductService;

import java.io.IOException;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class JtOrderServiceTest extends AbstractPostgresTest {

    static final FakeJt FAKE;

    static {
        try {
            FAKE = new FakeJt();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void jt(DynamicPropertyRegistry r) {
        r.add("app.jt.enabled", () -> "true");
        r.add("app.jt.base-url", FAKE::url);
        r.add("app.jt.api-account", () -> "tk-gia");
        r.add("app.jt.private-key", () -> "khoa-gia");
        r.add("app.jt.customer-code", () -> "KH-GIA");
        r.add("app.jt.password", () -> "mat-khau-gia");
        r.add("app.jt.sender-name", () -> "Shop");
        r.add("app.jt.sender-phone", () -> "0912000000");
        r.add("app.jt.sender-province-code", () -> "01");
        r.add("app.jt.sender-ward-code", () -> "00004");
        r.add("app.jt.sender-address", () -> "so 1");
    }

    @Autowired
    JtOrderService jtOrders;
    @Autowired
    AutoOrderPolicy auto;
    @Autowired
    OrderService orders;
    @Autowired
    ProductService products;
    @Autowired
    WebApplicationContext context;

    long ao;

    @BeforeEach
    void seed() {
        FAKE.reset();
        ao = products.create("Áo điều hòa", "L", "250000", null, 400, "admin");
    }

    private long draft(String phone, int quantity) {
        return orders.create(new OrderService.NewOrder("WEB", phone, "Bác Lan", "số 5 phường Ba Đình, Hà Nội",
                List.of(new OrderService.Item(ao, quantity)), "", null, null, "admin"));
    }

    private Order order(long id) {
        return orders.find(id).orElseThrow();
    }

    private static String created(String bill) {
        return "{\"billCode\":\"" + bill + "\",\"txlogisticId\":\"x\",\"inquiryFee\":25000}";
    }

    @Test
    void taoThanhCongLuuMaVanDonVaKhongTaoLaiDuoc() {
        long id = draft("0912345678", 2);
        FAKE.ok(created("800000000001"));
        assertThat(jtOrders.create(id, "me")).isEqualTo(OrderStatus.DA_TAO);
        Order o = order(id);
        assertThat(o.billCode()).isEqualTo("800000000001");
        assertThat(o.jtFee()).isEqualTo(25_000);
        assertThat(o.jtEnv()).isEqualTo("THU");
        assertThat(o.autoCreated()).isFalse();
        assertThatThrownBy(() -> jtOrders.create(id, "me")).isInstanceOf(ImportException.class);
        assertThat(FAKE.calls).hasSize(1);
        assertThat(FAKE.calls.getFirst().bizContent()).contains("\"mobile\":\"0912345678\"").contains(o.jtRef());
    }

    @Test
    void donThieuThongTinThiKhongGoiJt() {
        long id = orders.create(new OrderService.NewOrder("WEB", "0912345678", "Bác", "Hà Nội", List.of(), "", null, null, "admin"));
        assertThatThrownBy(() -> jtOrders.create(id, "me")).hasMessageContaining("xã, phường");
        assertThat(FAKE.calls).isEmpty();
    }

    @Test
    void jtTuChoiThiThanhLoiVaSuaDuoc() {
        long id = draft("0912345678", 1);
        FAKE.reply("{\"code\":\"999009020\",\"msg\":\"No corresponding destination information was found.\"}");
        assertThat(jtOrders.create(id, "me")).isEqualTo(OrderStatus.LOI);
        assertThat(order(id).jtError()).startsWith("999009020");
        FAKE.ok(created("800000000002"));
        assertThat(jtOrders.create(id, "me")).isEqualTo(OrderStatus.DA_TAO);
    }

    @Test
    void khongRoThiKhongTaoLaiChoToiKhiJtXacNhanChuaCoDon() {
        long id = draft("0912345678", 1);
        String ref = order(id).jtRef();
        FAKE.status(502);
        assertThat(jtOrders.create(id, "me")).isEqualTo(OrderStatus.CHUA_RO);
        assertThatThrownBy(() -> jtOrders.create(id, "me")).hasMessageContaining("Kiểm lại");
        FAKE.status(502); // kiểm cũng không được thì vẫn chưa cho thử lại
        assertThat(jtOrders.check(id)).contains("Chưa kiểm được");
        assertThatThrownBy(() -> jtOrders.create(id, "me")).hasMessageContaining("Kiểm lại");
        FAKE.reply("{\"code\":\"999001030\",\"msg\":\"password is incorrect\"}"); // lỗi khác không phải "không có đơn"
        assertThat(jtOrders.check(id)).contains("Chưa kiểm được");
        FAKE.reply("{\"code\":\"999002000\",\"msg\":\"Data not found\"}");
        assertThat(jtOrders.check(id)).isEqualTo(JtOrderService.CHECKED_NOT_FOUND);
        // giá đổi sau lần gửi đầu: thử lại vẫn gửi đúng nội dung cũ
        products.update(ao, "Áo điều hòa", "L", "300000", null, 400, "admin");
        FAKE.ok(created("800000000003"));
        assertThat(jtOrders.create(id, "me")).isEqualTo(OrderStatus.DA_TAO);
        assertThat(FAKE.calls.getLast().bizContent()).contains("\"codMoney\":\"250000\"");
        assertThat(FAKE.calls.getLast().bizContent()).contains(ref);
    }

    @Test
    void jtBaoTrungMaThiHoiPhieuDeLayMaVanDon() {
        long id = draft("0912345678", 1);
        FAKE.reply("{\"code\":\"145003204\",\"msg\":\"Duplicate order\"}").ok("{\"billCode\":\"800000000004\"}");
        assertThat(jtOrders.create(id, "me")).isEqualTo(OrderStatus.DA_TAO);
        assertThat(order(id).billCode()).isEqualTo("800000000004");
        assertThat(FAKE.calls).extracting(FakeJt.Call::path).containsExactly("/api/order/addOrder", "/api/order/printOrder");
    }

    @Test
    void dongDangTaoQuaLauThanhChuaRo() {
        long id = draft("0912345678", 1);
        jdbc.sql("UPDATE sales_order SET status = 'DANG_TAO', updated_at = now() - INTERVAL '10 minutes' WHERE id = :id").param("id", id).update();
        jtOrders.sweepStale();
        assertThat(order(id).status()).isEqualTo(OrderStatus.CHUA_RO);
    }

    @Test
    void huyCanLyDoTuChoiThiGiuNguyenVaHuyRoiTaoLaiChepDon() {
        long id = draft("0912345678", 2);
        FAKE.ok(created("800000000005"));
        jtOrders.create(id, "me");
        assertThatThrownBy(() -> jtOrders.cancel(id, "  ")).hasMessageContaining("lý do");
        FAKE.reply("{\"code\":\"999010010\",\"msg\":\"The order status cannot be canceled.\"}");
        assertThatThrownBy(() -> jtOrders.cancel(id, "khách đổi ý")).hasMessageContaining("không cho hủy");
        assertThat(order(id).status()).isEqualTo(OrderStatus.DA_TAO);
        FAKE.status(500);
        assertThatThrownBy(() -> jtOrders.cancel(id, "khách đổi ý")).hasMessageContaining("Chưa rõ");
        assertThat(order(id).status()).isEqualTo(OrderStatus.DA_TAO);
        FAKE.ok("{\"billCode\":\"800000000005\"}");
        long copy = jtOrders.cancelAndRecreate(id, "đổi cỡ", "me");
        assertThat(order(id).status()).isEqualTo(OrderStatus.HUY);
        assertThat(order(copy).status()).isEqualTo(OrderStatus.NHAP);
        assertThat(order(copy).jtRef()).isNotEqualTo(order(id).jtRef());
        assertThat(order(copy).wardCode()).isEqualTo("00004");
        assertThat(order(copy).itemCount()).isEqualTo(2);
    }

    @Test
    void inPhieuTraHanhTrinhXemCuocVaKhongTronMoiTruong() {
        long id = draft("0912345678", 1);
        FAKE.ok("{\"price\":\"22000\",\"codfee\":\"0\",\"insurancefee\":\"0\"}");
        assertThat(jtOrders.quote(id).price()).isEqualTo("22000");
        FAKE.ok(created("800000000006"));
        jtOrders.create(id, "me");
        FAKE.ok("{\"base64EncodeContent\":\"" + Base64.getEncoder().encodeToString("%PDF-gia".getBytes()) + "\"}");
        assertThat(new String(jtOrders.label(id))).isEqualTo("%PDF-gia");
        FAKE.ok("[{\"billCode\":\"800000000006\",\"details\":["
                + "{\"scanTime\":\"2026-12-02 10:00:00\",\"scanTypeName\":\"Nhận hàng\",\"scanNetworkProvince\":\"Hà Nội\",\"staffName\":\"An\"},"
                + "{\"scanTime\":\"2026-12-02 12:00:00\",\"scanTypeName\":\"Gửi hàng\"}]}]");
        assertThat(jtOrders.track(id)).extracting(JtOrderService.Scan::status).containsExactly("Gửi hàng", "Nhận hàng");
        jdbc.sql("UPDATE sales_order SET jt_env = 'THAT' WHERE id = :id").param("id", id).update();
        int calls = FAKE.calls.size();
        assertThatThrownBy(() -> jtOrders.cancel(id, "x")).hasMessageContaining("môi trường");
        assertThatThrownBy(() -> jtOrders.label(id)).hasMessageContaining("môi trường");
        assertThat(FAKE.calls).hasSize(calls);
    }

    @Test
    void tuTaoMacDinhTatVaGhiLyDoVaoDon() {
        long id = draft("0912345678", 1);
        assertThat(auto.enabled()).isFalse();
        assertThat(jtOrders.autoCreate(id)).isFalse();
        assertThat(order(id).reviewReason()).contains("đang tắt");
        assertThat(order(id).status()).isEqualTo(OrderStatus.NHAP);
        assertThat(FAKE.calls).isEmpty();
    }

    @Test
    void tuTaoTheoTranMoiDonMoiKhachMoiNgayVaDonGiongHet() {
        auto.enable("admin");
        long big = draft("0912345611", 5);
        assertThat(jtOrders.autoCreate(big)).isFalse();
        assertThat(order(big).reviewReason()).contains("Quá 3 món").contains("vượt 1.000.000");

        long first = draft("0912345622", 1);
        FAKE.ok(created("800000000007"));
        assertThat(jtOrders.autoCreate(first)).isTrue();
        assertThat(order(first).autoCreated()).isTrue();

        long second = draft("0912345622", 2);
        assertThat(jtOrders.autoCreate(second)).isFalse();
        assertThat(order(second).reviewReason()).contains("đủ số đơn tự tạo hôm nay");

        auto.saveCaps(3, 1_000_000, 5, 20, "admin");
        long twin = draft("0912345622", 1);
        assertThat(jtOrders.autoCreate(twin)).isFalse();
        assertThat(order(twin).reviewReason()).contains("giống hệt");

        auto.saveCaps(3, 1_000_000, 1, 1, "admin");
        long other = draft("0912345633", 1);
        assertThat(jtOrders.autoCreate(other)).isFalse();
        assertThat(order(other).reviewReason()).contains("trong ngày");
        assertThat(FAKE.calls).hasSize(1);
    }

    @Test
    void tuDungKhiJtLoiBaLanHoacHaiDonBiDanhDauSai() {
        auto.enable("admin");
        for (int i = 0; i < 3; i++) {
            FAKE.status(500);
            assertThat(jtOrders.autoCreate(draft("091234564" + i, 1))).isFalse();
        }
        assertThat(auto.enabled()).isFalse();
        assertThat(auto.stopReason()).contains("3 lần");

        auto.enable("admin");
        long a = draft("0912345651", 1);
        long b = draft("0912345652", 1);
        FAKE.ok(created("800000000008")).ok(created("800000000009"));
        assertThat(jtOrders.autoCreate(a)).isTrue();
        assertThat(jtOrders.autoCreate(b)).isTrue();
        jtOrders.markWrong(a, "me");
        assertThat(auto.enabled()).isTrue();
        assertThatThrownBy(() -> jtOrders.markWrong(a, "me")).isInstanceOf(ImportException.class);
        jtOrders.markWrong(b, "me");
        assertThat(auto.enabled()).isFalse();
    }

    @Test
    void trangDonCoNutJtCanXacNhanVaCsrf() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = user("admin").roles("OWNER");
        long id = draft("0912345678", 1);
        mvc.perform(get("/orders/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tạo đơn trên J&amp;T")))
                .andExpect(content().string(containsString("THỬ")));
        mvc.perform(post("/orders/" + id + "/jt/create").with(owner).param("confirm", "true")).andExpect(status().isForbidden());
        mvc.perform(post("/orders/" + id + "/jt/create").with(owner).with(csrf()).header("Referer", "http://localhost/orders/" + id))
                .andExpect(status().is3xxRedirection());
        assertThat(FAKE.calls).isEmpty();
        FAKE.ok(created("800000000010"));
        mvc.perform(post("/orders/" + id + "/jt/create").with(owner).with(csrf()).param("confirm", "true"));
        mvc.perform(get("/orders/" + id).with(owner))
                .andExpect(content().string(containsString("800000000010")))
                .andExpect(content().string(containsString("Hủy và tạo lại")));
        mvc.perform(get("/orders").with(owner)).andExpect(content().string(containsString("Tự tạo đơn")));
        mvc.perform(post("/orders/auto/enable").with(owner).with(csrf()).param("confirm", "true")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/orders").with(owner)).andExpect(content().string(containsString("Dừng tạo đơn tự động")));
        mvc.perform(post("/orders/auto/stop").with(owner).with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(auto.enabled()).isFalse();
    }
}
