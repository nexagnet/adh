package vn.shop.crm.ai.decision;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Gọi API quyết định của TypeSafe (Jev): {@code POST https://api.typesafe.ai/v1/systemone}, hoặc {@code /api/alpha/decisions} của OpenRouter khi dùng khóa OpenRouter (cùng khuôn yêu cầu và trả lời). Không chuyển hướng (khỏi gửi khóa sang nơi lạ), hết giờ chờ ngắn,
 * không thử lại (đã có trần lượt và cầu dao ở {@link DecisionGate}). Không bao giờ ghi khóa, trạng thái hay câu trả lời vào log
 * hoặc thông điệp lỗi; chỉ ghi mã HTTP. Mọi câu trả lời được kiểm khuôn: sai kiểu, thiếu câu, phương án lạ, xác suất ngoài [0,1]
 * đều thành {@link DecisionUnavailableException}, không bao giờ đoán hộ.
 */
public class JevClient implements DecisionClient {

    private static final Logger log = LoggerFactory.getLogger(JevClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Trần cứng độ dài trạng thái gửi đi (ký tự): nội dung của adh luôn ngắn, dài hơn là có lỗi ở nơi gọi. */
    static final int MAX_STATE_CHARS = 8000;

    private final HttpClient http;
    private final URI endpoint;
    private final String key;
    private final String model;
    private final Duration timeout;

    public JevClient(JevProperties props) {
        this(props, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NEVER).build());
    }

    JevClient(JevProperties props, HttpClient http) {
        URI uri = URI.create(props.resolvedUrl());
        boolean local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        if (!"https".equals(uri.getScheme()) && !(local && "http".equals(uri.getScheme()))) {
            // khóa API không bao giờ đi trên đường không mã hóa
            throw new IllegalStateException("APP_JEV_URL phải là địa chỉ https.");
        }
        this.endpoint = uri;
        this.key = props.apiKey();
        this.model = props.resolvedModel();
        this.timeout = Duration.ofSeconds(props.timeoutSeconds());
        this.http = http;
    }

    @Override
    public Map<String, Answer> decide(String state, Map<String, Question> questions) {
        if (state == null || state.isBlank() || state.length() > MAX_STATE_CHARS) {
            throw new DecisionUnavailableException("Trạng thái gửi Jev rỗng hoặc quá dài");
        }
        if (questions == null || questions.isEmpty() || questions.size() > 20) {
            throw new DecisionUnavailableException("Số câu hỏi gửi Jev không hợp lệ");
        }
        Map<String, Object> qs = new LinkedHashMap<>();
        questions.forEach((name, q) -> {
            if (!Question.OPTION_KEY.matcher(name).matches()) {
                throw new DecisionUnavailableException("Tên câu hỏi không hợp lệ");
            }
            qs.put(name, body(q));
        });
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("state", state);
        body.put("questions", qs);
        try {
            HttpRequest req = HttpRequest.newBuilder(endpoint).timeout(timeout)
                    .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warn("Jev trả mã HTTP {}", res.statusCode());
                throw new DecisionUnavailableException("Jev trả mã " + res.statusCode());
            }
            return parse(JSON.readTree(res.body()).path("answers"), questions);
        } catch (DecisionUnavailableException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DecisionUnavailableException("Bị ngắt khi chờ Jev");
        } catch (IOException | RuntimeException e) {
            log.warn("Không gọi được Jev: {}", e.getClass().getSimpleName());
            throw new DecisionUnavailableException("Không gọi được Jev (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static Map<String, Object> body(Question q) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (q) {
            case Question.Noul n -> {
                m.put("type", "noul");
                m.put("instructions", n.instructions());
            }
            case Question.Choice c -> {
                m.put("type", "choice");
                m.put("instructions", c.instructions());
                m.put("criteria", c.options());
            }
        }
        return m;
    }

    static Map<String, Answer> parse(JsonNode answers, Map<String, Question> questions) {
        Map<String, Answer> out = new LinkedHashMap<>();
        for (var e : questions.entrySet()) {
            JsonNode a = answers.path(e.getKey());
            if (a.isMissingNode() || a.isNull()) {
                throw new DecisionUnavailableException("Jev thiếu câu trả lời");
            }
            out.put(e.getKey(), switch (e.getValue()) {
                case Question.Noul n -> new Answer.Noul(probability(a.path("noul"), "noul".equals(a.path("type").asString(""))));
                case Question.Choice c -> choice(a, c);
            });
        }
        return out;
    }

    private static Answer.Choice choice(JsonNode a, Question.Choice q) {
        if (!"choice".equals(a.path("type").asString(""))) {
            throw new DecisionUnavailableException("Jev trả sai kiểu câu trả lời");
        }
        JsonNode c = a.path("choice");
        if (!c.isString() || !q.options().containsKey(c.asString())) {
            throw new DecisionUnavailableException("Jev trả phương án lạ");
        }
        Map<String, Double> probs = new LinkedHashMap<>();
        JsonNode p = a.path("probabilities");
        if (p.isObject()) {
            for (String name : q.options().keySet()) {
                if (p.has(name)) {
                    probs.put(name, probability(p.path(name), true));
                }
            }
        }
        double conf = a.has("confidence") ? probability(a.path("confidence"), true) : 0;
        return new Answer.Choice(c.asString(), conf, probs);
    }

    private static double probability(JsonNode n, boolean typeOk) {
        if (!typeOk || !n.isNumber()) {
            throw new DecisionUnavailableException("Jev trả sai kiểu câu trả lời");
        }
        double v = n.asDouble();
        if (Double.isNaN(v) || v < 0 || v > 1) {
            throw new DecisionUnavailableException("Jev trả xác suất ngoài khoảng 0 đến 1");
        }
        return v;
    }
}
