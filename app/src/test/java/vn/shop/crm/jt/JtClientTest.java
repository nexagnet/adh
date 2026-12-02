package vn.shop.crm.jt;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JtClientTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASSWORD_HASH = "499D9AD9B083974D6D4A896460CC483F"; // md5("mat-khau-gia" + hằng số J&T), tính bằng md5sum

    FakeJt fake;
    JtGateway gateway;

    static JtProperties props(String url, boolean live) {
        return new JtProperties(true, live, "tk-gia", "khoa-gia", "KH-GIA", "mat-khau-gia", url, "Shop", "0912000000", "01", "00004",
                "so 1", "PP_PM", "A6", 5);
    }

    @BeforeEach
    void start() throws IOException {
        fake = new FakeJt();
        gateway = new JtGateway(new JtClient(props(fake.url(), false)), props(fake.url(), false));
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    private static JtParcel parcel() {
        return new JtParcel("ADH1T1", new JtParcel.Party("Shop", "0912000000", "Hà Nội", "Phường Ba Đình", "số 1"),
                new JtParcel.Party("Bác Lan", "0912345678", "Hồ Chí Minh", "Phường Phú Lợi", "số 5"), 500_000, 500_000, 400, "gọi trước",
                List.of(new JtParcel.Item("Áo điều hòa (L)", 2, 250_000)));
    }

    @Test
    void chuKyVaMatKhauTheoCongThucCuaJt() {
        assertThat(JtSigner.digest("{\"a\":\"1\"}", "khoa-gia")).isEqualTo("g6en7daTw1J2r32sUQCoqg==");
        assertThat(JtSigner.passwordHash("mat-khau-gia")).isEqualTo(PASSWORD_HASH);
    }

    @Test
    void taoDonGuiDungDuongDanHeaderVaTruong() {
        fake.ok("{\"billCode\":\"800000000001\",\"txlogisticId\":\"ADH1T1\",\"inquiryFee\":25000}");
        JtResult r = gateway.createOrder(parcel());
        assertThat(r).isInstanceOf(JtResult.Ok.class);
        assertThat(((JtResult.Ok) r).data().get("billCode").asString()).isEqualTo("800000000001");
        FakeJt.Call call = fake.calls.getFirst();
        assertThat(call.path()).isEqualTo("/api/order/addOrder");
        assertThat(call.apiAccount()).isEqualTo("tk-gia");
        assertThat(call.digest()).isEqualTo(JtSigner.digest(call.bizContent(), "khoa-gia"));
        assertThat(Long.parseLong(call.timestamp())).isPositive();
        JsonNode biz = JSON.readTree(call.bizContent());
        assertThat(biz.get("customerCode").asString()).isEqualTo("KH-GIA");
        assertThat(biz.get("password").asString()).isEqualTo(PASSWORD_HASH);
        assertThat(call.bizContent()).doesNotContain("mat-khau-gia").doesNotContain("khoa-gia");
        assertThat(biz.get("txlogisticId").asString()).isEqualTo("ADH1T1");
        assertThat(biz.get("selfAddress").asString()).isEqualTo("1");
        assertThat(biz.get("payType").asString()).isEqualTo("PP_PM");
        assertThat(biz.get("codMoney").asString()).isEqualTo("500000");
        assertThat(biz.get("receiver").get("area").asString()).isEqualTo("Phường Phú Lợi");
        assertThat(biz.get("receiver").has("city")).isFalse();
        assertThat(biz.get("packageInfo").get("weight").asString()).isEqualTo("0.40");
        assertThat(biz.get("items").get(0).get("englishName").asString()).isEqualTo("Ao dieu hoa (L)");
        assertThat(biz.get("totalQuantity").asInt()).isEqualTo(2);
    }

    @Test
    void jtTuChoiThiBaoMaVaLoi() {
        fake.reply("{\"code\":\"999001030\",\"msg\":\"Customer code or password is incorrect.\"}");
        JtResult r = gateway.cancelOrder("ADH1T1", "khách đổi ý");
        assertThat(r).isEqualTo(new JtResult.Rejected("999001030", "Customer code or password is incorrect."));
        assertThat(fake.calls.getFirst().path()).isEqualTo("/api/order/cancelOrder");
    }

    @Test
    void khongRoKetQuaKhiLoiHttpTraLoiLaHoacKhongNoiDuoc() throws IOException {
        fake.status(502).reply("<html>").reply("{\"msg\":\"x\"}");
        assertThat(gateway.createOrder(parcel())).isInstanceOf(JtResult.Unknown.class);
        assertThat(gateway.createOrder(parcel())).isInstanceOf(JtResult.Unknown.class);
        assertThat(gateway.createOrder(parcel())).isInstanceOf(JtResult.Unknown.class);
        assertThat(fake.calls).hasSize(3); // không tự gọi lại
        FakeJt dead = new FakeJt();
        String url = dead.url();
        dead.close();
        JtGateway down = new JtGateway(new JtClient(props(url, false)), props(url, false));
        assertThat(down.createOrder(parcel())).isInstanceOf(JtResult.Unknown.class);
    }

    @Test
    void macDinhGoiMoiTruongThuVaDiaChiGhiDeChiDuocLaLocalhost() {
        assertThat(JtClient.baseUrl(props("", false))).isEqualTo("https://demoopenapi.jtexpress.vn/webopenplatformapi/api");
        assertThat(JtClient.baseUrl(props("", true))).isEqualTo("https://ylopenapi.jtexpress.vn/webopenplatformapi/api");
        assertThatThrownBy(() -> JtClient.baseUrl(props("https://noi-la.example/api", false))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void batMaThieuKhoaHoacNguoiGuiSaiThiBaoRaTen() {
        assertThat(JtConfig.missing(props("", false))).isEmpty();
        JtProperties thieu = new JtProperties(true, false, "", "", "", "", "", "", "12", "01", "25750", "", "CC_CASH", "A6", 5);
        assertThat(JtConfig.missing(thieu)).contains("APP_JT_API_ACCOUNT", "APP_JT_PRIVATE_KEY", "APP_JT_CUSTOMER_CODE",
                "APP_JT_PASSWORD", "APP_JT_SENDER_NAME", "APP_JT_SENDER_PHONE", "APP_JT_SENDER_WARD_CODE", "APP_JT_SENDER_ADDRESS",
                "APP_JT_PAY_TYPE (PP_PM hoặc PP_CASH)");
    }

    @Test
    void chiMotChoGoiDuongDanTaoDonVaKhongCoSoNgauNhien() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<Path> java = files.filter(f -> f.toString().endsWith(".java")).toList();
            List<String> callers = java.stream().filter(f -> read(f).contains("/order/addOrder")).map(f -> f.getFileName().toString()).toList();
            assertThat(callers).containsExactly("JtGateway.java");
            assertThat(java.stream().filter(f -> f.toString().replace('\\', '/').contains("/crm/jt/")))
                    .isNotEmpty().allSatisfy(f -> assertThat(read(f)).doesNotContain("Random"));
        }
    }

    private static String read(Path f) {
        try {
            return Files.readString(f);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
