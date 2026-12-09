package vn.shop.crm.ai.decision;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Lớp gọi Jev: đúng địa chỉ, khóa chỉ ở tiêu đề, kiểm khuôn câu trả lời, lỗi nào cũng thành DecisionUnavailableException không lộ khóa. */
class JevClientTest {

    private static final String KEY = "khoa-thu-khong-that-123456";
    private HttpServer server;
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String reply = "";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            path.set(ex.getRequestURI().getPath());
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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

    private JevClient client() {
        return new JevClient(new JevProperties(true, KEY, "jev-1.14.0", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/systemone", 100, 2));
    }

    private static Map<String, Question> questions() {
        Map<String, Question> qs = new LinkedHashMap<>();
        qs.put("nghia", new Question.Choice("Trạng thái này nghĩa là gì", Map.of("DELIVERED", "Đã giao xong", "KHONG_RO", "Không chắc")));
        qs.put("la_doi", new Question.Noul("Đây là đơn đổi hàng"));
        return qs;
    }

    @Test
    void goiDungDiaChiVoiKhoOTieuDeVaTraDungKieu() {
        reply = """
                {"model":"jev-1.14.0","answers":{
                  "nghia":{"type":"choice","choice":"DELIVERED","confidence":0.9,"probabilities":{"DELIVERED":0.93,"KHONG_RO":0.07}},
                  "la_doi":{"type":"noul","noul":0.12}},
                 "usage":{"input_tokens":10,"output_tokens":3}}""";
        Map<String, Answer> out = client().decide("Đã ký nhận", questions());
        assertThat(path.get()).isEqualTo("/v1/systemone");
        assertThat(auth.get()).isEqualTo("Bearer " + KEY);
        assertThat(body.get()).contains("\"model\":\"jev-1.14.0\"").contains("Đã ký nhận").contains("\"type\":\"choice\"")
                .contains("\"criteria\":{").contains("\"DELIVERED\":\"Đã giao xong\"").contains("\"type\":\"noul\"").doesNotContain(KEY);
        Answer.Choice c = (Answer.Choice) out.get("nghia");
        assertThat(c.choice()).isEqualTo("DELIVERED");
        assertThat(c.confident(0.9)).contains("DELIVERED");
        assertThat(c.confident(0.95)).isEmpty();
        assertThat(((Answer.Noul) out.get("la_doi")).probability()).isEqualTo(0.12);
    }

    @Test
    void khongRoHayDuoiNguongThiKhongChapNhan() {
        Answer.Choice unsure = new Answer.Choice("KHONG_RO", 0.99, Map.of("KHONG_RO", 0.99));
        assertThat(unsure.confident(0.5)).isEmpty();
        Answer.Choice low = new Answer.Choice("DELIVERED", 0.99, Map.of("DELIVERED", 0.6, "KHONG_RO", 0.4));
        assertThat(low.confident(0.8)).isEmpty();
    }

    @Test
    void khuonSaiLaLoiKhongDoanHo() {
        for (String bad : new String[]{
                "{\"answers\":{}}",
                "{\"answers\":{\"nghia\":{\"type\":\"choice\",\"choice\":\"PHUONG_AN_LA\",\"confidence\":1}," + "\"la_doi\":{\"type\":\"noul\",\"noul\":0.1}}}",
                "{\"answers\":{\"nghia\":{\"type\":\"noul\",\"noul\":0.5},\"la_doi\":{\"type\":\"noul\",\"noul\":0.1}}}",
                "{\"answers\":{\"nghia\":{\"type\":\"choice\",\"choice\":\"DELIVERED\",\"confidence\":1},\"la_doi\":{\"type\":\"noul\",\"noul\":1.5}}}",
                "{\"answers\":{\"nghia\":{\"type\":\"choice\",\"choice\":\"DELIVERED\",\"confidence\":1},\"la_doi\":{\"type\":\"noul\",\"noul\":\"cao\"}}}",
                "khong phai json"}) {
            reply = bad;
            assertThatThrownBy(() -> client().decide("x", questions()))
                    .isInstanceOf(DecisionClient.DecisionUnavailableException.class).hasMessageNotContaining(KEY);
        }
    }

    @Test
    void maHttpKhacHaiTramLaLoi() {
        status = 401;
        reply = "{}";
        assertThatThrownBy(() -> client().decide("x", questions()))
                .isInstanceOf(DecisionClient.DecisionUnavailableException.class).hasMessageContaining("401").hasMessageNotContaining(KEY);
    }

    @Test
    void khongKetNoiDuocLaLoiKhongLoKhoa() {
        int port = server.getAddress().getPort();
        server.stop(0);
        JevClient c = new JevClient(new JevProperties(true, KEY, "jev-1.14.0", "http://127.0.0.1:" + port + "/v1/systemone", 100, 2));
        assertThatThrownBy(() -> c.decide("x", questions()))
                .isInstanceOf(DecisionClient.DecisionUnavailableException.class).hasMessageNotContaining(KEY);
    }

    @Test
    void trangThaiRongHoacQuaDaiBiTuChoi() {
        assertThatThrownBy(() -> client().decide(" ", questions())).isInstanceOf(DecisionClient.DecisionUnavailableException.class);
        assertThatThrownBy(() -> client().decide("a".repeat(JevClient.MAX_STATE_CHARS + 1), questions()))
                .isInstanceOf(DecisionClient.DecisionUnavailableException.class);
        assertThatThrownBy(() -> client().decide("x", Map.of())).isInstanceOf(DecisionClient.DecisionUnavailableException.class);
    }

    @Test
    void khoaKhongBaoGioDiTrenDuongKhongMaHoa() {
        assertThatThrownBy(() -> new JevClient(new JevProperties(true, KEY, "jev-1.14.0", "http://api.example.com", 100, 2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cauChonPhaiCoKhongRoVaMoTaDayDu() {
        assertThatThrownBy(() -> new Question.Choice("h", Map.of("A", "a", "B", "b"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Question.Choice("h", Map.of("A", "a", "KHONG_RO", " "))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Question.Choice("h", Map.of("a b", "a", "KHONG_RO", "x"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void diaChiVaMoHinhMacDinhTheoLoaiKhoa() {
        JevProperties ts = new JevProperties(true, "khoa-typesafe", "", "", 100, 2);
        assertThat(ts.resolvedUrl()).isEqualTo("https://api.typesafe.ai/v1/systemone");
        assertThat(ts.resolvedModel()).isEqualTo("jev-1.14.0");
        JevProperties or = new JevProperties(true, "sk-or-v1-abc", "", "", 100, 2);
        assertThat(or.resolvedUrl()).isEqualTo("https://openrouter.ai/api/alpha/decisions");
        assertThat(or.resolvedModel()).isEqualTo("typesafe/jev-1.14");
        assertThat(JevProperties.pinned(new JevProperties(true, "k", "jev-latest", "", 1, 2).resolvedModel())).isFalse();
    }

    @Test
    void phienBanPhaiGhim() {
        assertThat(JevProperties.pinned("jev-1.14.0")).isTrue();
        assertThat(JevProperties.pinned("typesafe/jev-1.14")).isTrue();
        assertThat(JevProperties.pinned("jev-latest")).isFalse();
        assertThat(JevProperties.pinned("~typesafe/jev-latest")).isFalse();
        assertThat(JevProperties.pinned("jev-1.14")).isFalse();
        assertThat(JevProperties.pinned("")).isFalse();
    }
}
