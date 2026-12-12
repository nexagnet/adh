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
 * Gọi Jev ({@code POST /v1/systemone} của TypeSafe, hoặc {@code /api/alpha/decisions} của OpenRouter nếu khóa là khóa OpenRouter). Không chuyển hướng (khỏi gửi khóa sang nơi lạ), hết giờ chờ ngắn, không thử lại
 * (đã có trần lượt và cầu dao ở {@link DecisionGate}). Kiểm cứng đáp án: đủ mọi câu hỏi, đúng kiểu, phương án nằm trong tập đã gửi, xác suất trong 0..1;
 * thiếu hay lạ thì coi là không dùng được. Không bao giờ ghi khóa, câu hỏi hay nội dung khách vào log hoặc thông điệp lỗi.
 */
public class JevClient implements DecisionClient {

    private static final Logger log = LoggerFactory.getLogger(JevClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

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
            throw new IllegalStateException("APP_JEV_BASE_URL phải là địa chỉ https."); // khóa API không đi trên đường không mã hóa
        }
        if (!JevProperties.PINNED.matcher(props.resolvedModel()).matches()) {
            throw new IllegalStateException("APP_JEV_MODEL phải là phiên bản cụ thể như jev-1.14.0 (không dùng jev-latest).");
        }
        this.endpoint = uri;
        this.key = props.apiKey();
        this.model = props.resolvedModel();
        this.timeout = Duration.ofSeconds(props.timeoutSeconds());
        this.http = http;
    }

    @Override
    public Answers decide(String state, Map<String, Question> questions) {
        if (questions.isEmpty()) {
            throw new IllegalArgumentException("Cần ít nhất một câu hỏi");
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(endpoint).timeout(timeout)
                    .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body(state, questions)))).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                log.warn("Jev trả mã HTTP {}", res.statusCode());
                throw new DecisionUnavailableException("Jev trả mã " + res.statusCode());
            }
            return parse(JSON.readTree(res.body()), questions);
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

    /** Ảnh đi dạng base64 trong {@code assets}; cần đầu mục bật tính năng thử nghiệm của TypeSafe (docs.typesafe.ai/go/images). */
    @Override
    public Seen decideImage(String state, Map<String, Question> questions, Image image) {
        if (endpoint.getHost().endsWith("openrouter.ai")) {
            throw new DecisionUnavailableException("Khóa OpenRouter chưa gửi được ảnh cho Jev, cần khóa TypeSafe.");
        }
        Map<String, Object> body = body(state, questions);
        body.put("assets", Map.of(image.ref(), Map.of("type", "image", "format", image.format(),
                "data_base64", java.util.Base64.getEncoder().encodeToString(image.data()))));
        try {
            HttpRequest req = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .header("TypeSafe-Danger-Zone-Images", "true")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                // lệnh này không có chữ của khách nên đưa được đoạn đầu câu trả lời lỗi ra cho người xem
                String why = res.body() == null ? "" : res.body().replaceAll("\\s+", " ").strip();
                log.warn("Jev (ảnh) trả mã HTTP {}", res.statusCode());
                throw new DecisionUnavailableException("Jev trả mã " + res.statusCode() + ": " + why.substring(0, Math.min(200, why.length())));
            }
            JsonNode root = JSON.readTree(res.body());
            return new Seen(parse(root, questions), root.path("usage").path("input_tokens").asInt(0));
        } catch (DecisionUnavailableException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DecisionUnavailableException("Bị ngắt khi chờ Jev");
        } catch (IOException | RuntimeException e) {
            throw new DecisionUnavailableException("Không gọi được Jev (" + e.getClass().getSimpleName() + ")");
        }
    }

    private Map<String, Object> body(String state, Map<String, Question> questions) {
        Map<String, Object> qs = new LinkedHashMap<>();
        questions.forEach((name, q) -> qs.put(name, switch (q) {
            case Choice c -> Map.of("type", "choice", "instructions", c.instructions(), "criteria", c.options());
            case Noul n -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("type", "noul");
                m.put("instructions", n.instructions());
                if (n.whenTrue() != null && n.whenFalse() != null) {
                    m.put("criteria", Map.of("true", n.whenTrue(), "false", n.whenFalse()));
                }
                yield m;
            }
            case Score s -> Map.of("type", "score", "instructions", s.instructions(), "criteria", s.levels());
        }));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("state", state);
        body.put("questions", qs);
        return body;
    }

    static Answers parse(JsonNode root, Map<String, Question> questions) {
        JsonNode answers = root.path("answers");
        if (!answers.isObject()) {
            throw new DecisionUnavailableException("Jev trả lời sai khuôn");
        }
        Map<String, Answer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Question> e : questions.entrySet()) {
            JsonNode a = answers.get(e.getKey());
            if (a == null || !a.isObject()) {
                throw new DecisionUnavailableException("Jev thiếu đáp án");
            }
            out.put(e.getKey(), switch (e.getValue()) {
                case Choice c -> choice(a, c);
                case Noul n -> new NoulAnswer(prob(a.get("noul")));
                case Score s -> score(a, s);
            });
        }
        return new Answers(out, root.path("model").asString(""));
    }

    private static ChoiceAnswer choice(JsonNode a, Choice c) {
        JsonNode pick = a.get("choice");
        if (!"choice".equals(a.path("type").asString("")) || pick == null || !pick.isString() || !c.options().containsKey(pick.asString())) {
            throw new DecisionUnavailableException("Jev trả phương án lạ");
        }
        Map<String, Double> probs = new LinkedHashMap<>();
        JsonNode p = a.path("probabilities");
        for (String opt : c.options().keySet()) {
            probs.put(opt, prob(p.get(opt)));
        }
        return new ChoiceAnswer(pick.asString(), prob(a.get("confidence")), probs);
    }

    private static ScoreAnswer score(JsonNode a, Score s) {
        JsonNode v = a.get("score");
        if (!"score".equals(a.path("type").asString("")) || v == null || !v.isNumber()) {
            throw new DecisionUnavailableException("Jev trả điểm lạ");
        }
        double d = v.asDouble();
        if (Double.isNaN(d) || d < 0 || d > s.levels().size() - 1) {
            throw new DecisionUnavailableException("Jev trả điểm ngoài thang");
        }
        return new ScoreAnswer(d, prob(a.get("confidence")));
    }

    private static double prob(JsonNode n) {
        if (n == null || !n.isNumber()) {
            throw new DecisionUnavailableException("Jev trả xác suất lạ");
        }
        double d = n.asDouble();
        if (Double.isNaN(d) || d < 0 || d > 1) {
            throw new DecisionUnavailableException("Jev trả xác suất ngoài 0..1");
        }
        return d;
    }
}
