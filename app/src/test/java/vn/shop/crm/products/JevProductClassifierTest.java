package vn.shop.crm.products;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.shop.crm.contact.ProductGroup;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Bộ phân loại Jev: đúng địa chỉ, khóa chỉ ở tiêu đề, đổi xác suất thành nhóm, lỗi nào cũng thành "không có đề xuất". */
class JevProductClassifierTest {

    private static final String KEY = "sk-or-test-khong-that-123";
    private HttpServer server;
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String reply = answers(0.97, 0.02, 0.01);

    private static String answers(double ao, double pin, double other) {
        return "{\"model\":\"typesafe/jev-1.14\",\"answers\":{"
                + "\"AO_DIEU_HOA\":{\"type\":\"noul\",\"noul\":" + ao + "},"
                + "\"PIN\":{\"type\":\"noul\",\"noul\":" + pin + "},"
                + "\"PHU_KIEN_KHAC\":{\"type\":\"noul\",\"noul\":" + other + "}}}";
    }

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            path.set(ex.getRequestURI().getPath());
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private JevProductClassifier jev(String key) {
        return new JevProductClassifier(new ProductAiProperties("jev", key,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/systemone", "jev-latest", 2));
    }

    private static List<ProductAiClassifier.Item> one() {
        return List.of(new ProductAiClassifier.Item(7, "Áo điều hòa quạt đôi", "Size L"));
    }

    @Test
    void goiDungDiaChiKhoOTieuDeVaChiGuiTenSanPham() {
        var out = jev(KEY).classify(one());
        assertThat(path.get()).isEqualTo("/v1/systemone");
        assertThat(auth.get()).isEqualTo("Bearer " + KEY);
        assertThat(bodies.getFirst()).contains("Áo điều hòa quạt đôi").contains("Size L").contains("\"model\":\"jev-latest\"")
                .contains("\"type\":\"noul\"").doesNotContain(KEY);
        assertThat(out).isPresent();
        assertThat(out.get()).singleElement().satisfies(s -> {
            assertThat(s.id()).isEqualTo(7);
            assertThat(s.groups()).containsExactly(ProductGroup.AO_DIEU_HOA);
            assertThat(s.confidence()).isEqualTo(0.97);
        });
    }

    @Test
    void nhieuNhomVaDoChacLaMucThapNhat() {
        var s = JevProductClassifier.decide(1, Map.of(ProductGroup.AO_DIEU_HOA, 0.9, ProductGroup.PIN, 0.7,
                ProductGroup.PHU_KIEN_KHAC, 0.05)).orElseThrow();
        assertThat(s.groups()).containsExactlyInAnyOrder(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN);
        assertThat(s.confidence()).isEqualTo(0.7);
        // không nhóm nào từ 0,5: không đề xuất
        assertThat(JevProductClassifier.decide(1, Map.of(ProductGroup.AO_DIEU_HOA, 0.2, ProductGroup.PIN, 0.3,
                ProductGroup.PHU_KIEN_KHAC, 0.4))).isEmpty();
    }

    @Test
    void khongKhoThiTatVaLoiNaoCungThanhKhongCoDeXuat() {
        assertThat(jev("").enabled()).isFalse();
        assertThat(jev("").classify(one())).isEmpty();
        assertThat(bodies).isEmpty();

        status = 500;
        assertThat(jev(KEY).classify(one())).isEmpty();
        status = 200;
        reply = "không phải json";
        assertThat(jev(KEY).classify(one())).isEmpty();
        reply = "{\"answers\":{\"AO_DIEU_HOA\":{\"type\":\"noul\",\"noul\":1.7}}}";
        assertThat(jev(KEY).classify(one())).isEmpty();
        reply = "{\"answers\":{\"AO_DIEU_HOA\":{\"type\":\"noul\",\"noul\":0.9}}}"; // thiếu hai câu
        assertThat(jev(KEY).classify(one())).isEmpty();
    }

    @Test
    void chiNhanDiaChiHttps() {
        assertThatThrownBy(() -> new JevProductClassifier(new ProductAiProperties("jev", KEY,
                "http://example.com/api", "m", 2))).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void tuChonDiaChiVaMoHinhTheoLoaiKhoa() {
        var ts = new ProductAiProperties("jev", "tsk-abc", "", "", 2);
        assertThat(ts.resolvedJevUrl()).isEqualTo("https://api.typesafe.ai/v1/systemone");
        assertThat(ts.resolvedJevModel()).isEqualTo("jev-latest");
        var or = new ProductAiProperties("jev", "sk-or-v1-abc", "", "", 2);
        assertThat(or.resolvedJevUrl()).isEqualTo("https://openrouter.ai/api/alpha/decisions");
        assertThat(or.resolvedJevModel()).isEqualTo("typesafe/jev-1.14");
        assertThat(new ProductAiProperties("jev", "sk-or-x", "https://x.example/d", "m1", 2).resolvedJevUrl()).isEqualTo("https://x.example/d");
    }
}
