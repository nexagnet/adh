package vn.shop.crm.ai.decision;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.shop.crm.ai.decision.DecisionClient.Choice;
import vn.shop.crm.ai.decision.DecisionClient.Noul;
import vn.shop.crm.ai.decision.DecisionClient.Question;
import vn.shop.crm.ai.decision.DecisionClient.Score;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Lớp gọi Jev: đúng địa chỉ, khóa chỉ ở tiêu đề, kiểm cứng đáp án, lỗi nào cũng thành DecisionUnavailableException không lộ khóa. */
class JevClientTest {

    private static final String KEY = "khoa-thu-khong-that-123456";
    private HttpServer server;
    private final AtomicReference<String> auth = new AtomicReference<>();
    private final AtomicReference<String> imagesHeader = new AtomicReference<>();
    private final AtomicReference<String> body = new AtomicReference<>();
    private final AtomicReference<String> path = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String reply;

    private static final String OK = """
            {"model":"jev-1.14.0","answers":{
              "y_dinh":{"type":"choice","choice":"CAU_HOI","confidence":0.9,"probabilities":{"A":0.05,"CAU_HOI":0.9,"B":0.05}},
              "stop":{"type":"noul","noul":0.02},
              "gap":{"type":"score","score":0.59,"confidence":0.38,"legend":{"0":"a","1":"b","2":"c"},"probabilities":{"0":0.41,"1":0.59,"2":0.0}}},
             "usage":{"input_tokens":428,"output_tokens":73}}""";

    @BeforeEach
    void start() throws Exception {
        reply = OK;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            imagesHeader.set(ex.getRequestHeaders().getFirst("TypeSafe-Danger-Zone-Images"));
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

    private JevClient client(String model) {
        return new JevClient(props(model, KEY, "http://127.0.0.1:" + server.getAddress().getPort()));
    }

    private static JevProperties props(String model, String key, String base) {
        return new JevProperties(true, key, model, base, 100, 2, "SHADOW", 0.9, 0.9);
    }

    @Test
    void guiKemAnhVaDocSoToken() {
        reply = """
                {"model":"jev-1.14.0","answers":{"co_pin":{"type":"noul","noul":0.8}},"usage":{"input_tokens":900,"output_tokens":1}}""";
        Map<String, Question> q = Map.of("co_pin", new Noul("Ảnh img-1 có pin không?", null, null));

        var seen = client("jev-1.14.0").decideImage("Ảnh sản phẩm: img-1", q, new DecisionClient.Image("img-1", "jpg", new byte[] {1, 2, 3}));

        assertThat(seen.inputTokens()).isEqualTo(900);
        assertThat(seen.answers().noul("co_pin").probability()).isEqualTo(0.8);
        assertThat(imagesHeader.get()).isEqualTo("true");
        assertThat(body.get()).contains("\"assets\"").contains("\"img-1\"").contains("\"data_base64\":\"AQID\"").contains("\"format\":\"jpg\"");
    }

    private static Map<String, Question> questions() {
        Map<String, Question> q = new LinkedHashMap<>();
        Map<String, String> opts = new LinkedHashMap<>();
        opts.put("A", "phương án A");
        opts.put("CAU_HOI", "hỏi chung");
        opts.put("B", "phương án B");
        q.put("y_dinh", new Choice("Khách nhắn gì?", opts));
        q.put("stop", new Noul("Khách muốn ngừng?", "đúng", "sai"));
        q.put("gap", new Score("Gấp cỡ nào?", List.of("thường", "sớm", "gấp")));
        return q;
    }

    @Test
    void goiDungDiaChiVoiKhoOTieuDeVaDocDuCaBaKieu() {
        DecisionClient.Answers a = client("jev-1.14.0").decide("tin đã che", questions());
        assertThat(path.get()).isEqualTo("/v1/systemone");
        assertThat(auth.get()).isEqualTo("Bearer " + KEY);
        assertThat(body.get()).contains("\"model\":\"jev-1.14.0\"").contains("tin đã che").contains("\"type\":\"choice\"")
                .contains("\"type\":\"noul\"").contains("\"type\":\"score\"").contains("\"criteria\"").doesNotContain(KEY);
        assertThat(a.choice("y_dinh").choice()).isEqualTo("CAU_HOI");
        assertThat(a.choice("y_dinh").probabilities()).containsEntry("CAU_HOI", 0.9);
        assertThat(a.noul("stop").probability()).isEqualTo(0.02);
        assertThat(a.score("gap").score()).isEqualTo(0.59);
        assertThat(a.model()).isEqualTo("jev-1.14.0");
    }

    @Test
    void khongChoDungBiDanhVaKhongDungDuongKhongMaHoa() {
        assertThatThrownBy(() -> new JevClient(props("jev-latest", KEY, "https://api.typesafe.ai"))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JevClient(props("jev-1.14.0", KEY, "http://example.com"))).isInstanceOf(IllegalStateException.class);
        new JevClient(props("jev-1.13.0", KEY, "https://api.typesafe.ai")); // ghim phiên bản cụ thể thì được
    }

    @Test
    void khoaOpenRouterGoiDuongCuaOpenRouterVoiMoHinhMacDinhDaGhim() {
        JevProperties p = new JevProperties(true, "sk-or-abc", "", "", 100, 2, "SHADOW", 0.9, 0.9);
        assertThat(p.resolvedUrl()).isEqualTo("https://openrouter.ai/api/alpha/decisions");
        assertThat(p.resolvedModel()).isEqualTo("typesafe/jev-1.14");
        JevProperties t = new JevProperties(true, "khoa-typesafe", "", "", 100, 2, "SHADOW", 0.9, 0.9);
        assertThat(t.resolvedUrl()).isEqualTo("https://api.typesafe.ai/v1/systemone");
        assertThat(t.resolvedModel()).isEqualTo("jev-1.14.0");
        new JevClient(p);
        new JevClient(t);
    }

    @Test
    void loiNaoCungThanhKhongDungDuocKhongLoKhoa() {
        status = 500;
        assertThatThrownBy(() -> client("jev-1.14.0").decide("x", questions())).isInstanceOf(DecisionClient.DecisionUnavailableException.class)
                .hasMessageNotContaining(KEY);
        status = 200;
        for (String bad : List.of(
                "không phải json",
                "{\"answers\":{}}",
                OK.replace("\"choice\":\"CAU_HOI\"", "\"choice\":\"LA\""),
                OK.replace("\"noul\":0.02", "\"noul\":1.5"),
                OK.replace("\"score\":0.59", "\"score\":7"),
                OK.replace("\"type\":\"noul\",\"noul\":0.02", "\"type\":\"noul\""),
                OK.replace("\"A\":0.05,", ""))) {
            reply = bad;
            assertThatThrownBy(() -> client("jev-1.14.0").decide("x", questions())).as(bad).isInstanceOf(DecisionClient.DecisionUnavailableException.class);
        }
    }

    @Test
    void mayChuKhongTraLoiThanhKhongDungDuoc() {
        JevClient c = new JevClient(props("jev-1.14.0", KEY, "http://127.0.0.1:1"));
        assertThatThrownBy(() -> c.decide("x", questions())).isInstanceOf(DecisionClient.DecisionUnavailableException.class).hasMessageNotContaining(KEY);
    }
}
