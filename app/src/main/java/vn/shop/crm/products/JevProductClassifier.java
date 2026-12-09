package vn.shop.crm.products;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.shop.crm.contact.ProductGroup;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Đề xuất nhóm hàng bằng Jev của TypeSafe AI (mô hình quyết định: câu hỏi có kiểu vào, xác suất có kiểu ra, không có chữ tự do) qua API
 * của TypeSafe ({@code POST https://api.typesafe.ai/v1/systemone}) hoặc API quyết định của OpenRouter, tùy loại khóa ({@link ProductAiProperties}). Mỗi sản phẩm hỏi ba câu có/không, một câu cho mỗi nhóm; nhóm nào có xác suất
 * từ 0,5 thì được đề xuất, độ chắc là mức chắc thấp nhất trong ba câu. Chỉ gửi tên sản phẩm và phân loại hàng của shop, đã cắt ngắn.
 *
 * <p>Không chuyển hướng, chỉ https (khóa không đi trên đường không mã hóa), hết giờ chờ ngắn, không thử lại, không ghi khóa hay nội dung vào log.
 * Lỗi bất kỳ ở một lệnh gọi thì bỏ cả lô (người bấm lại sau). API này đang ở bản alpha nên mọi sai khuôn đều thành "không có đề xuất".
 */
public class JevProductClassifier implements ProductClassifierBackend {

    private static final Logger log = LoggerFactory.getLogger(JevProductClassifier.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static final Map<ProductGroup, String> QUESTIONS = Map.of(
            ProductGroup.AO_DIEU_HOA, "Sản phẩm này có phải là áo điều hòa (áo gắn quạt làm mát), kể cả bộ áo kèm quạt không?",
            ProductGroup.PIN, "Sản phẩm này có phải là pin hoặc bộ pin dùng cho áo điều hòa (hoặc có kèm pin trong bộ) không?",
            ProductGroup.PHU_KIEN_KHAC, "Sản phẩm này có phải là phụ kiện khác của áo điều hòa (quạt rời, củ sạc, dây cáp, túi...) không?");

    private final HttpClient http;
    private final URI endpoint;
    private final String key;
    private final String model;
    private final Duration timeout;

    public JevProductClassifier(ProductAiProperties props) {
        this(props, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    JevProductClassifier(ProductAiProperties props, HttpClient http) {
        URI uri = URI.create(props.resolvedJevUrl());
        boolean local = "localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost());
        if (!"https".equals(uri.getScheme()) && !(local && "http".equals(uri.getScheme()))) {
            throw new IllegalStateException("APP_PRODUCT_AI_JEV_URL phải là địa chỉ https.");
        }
        this.endpoint = uri;
        this.key = props.jevApiKey();
        this.model = props.resolvedJevModel();
        this.timeout = Duration.ofSeconds(props.jevTimeoutSeconds());
        this.http = http;
    }

    @Override
    public String name() {
        return "jev";
    }

    @Override
    public boolean enabled() {
        return !key.isBlank();
    }

    @Override
    public Optional<List<ProductAiClassifier.Suggestion>> classify(List<ProductAiClassifier.Item> items) {
        if (!enabled()) {
            return Optional.empty();
        }
        List<ProductAiClassifier.Suggestion> out = new ArrayList<>();
        for (ProductAiClassifier.Item it : items) {
            Optional<Map<ProductGroup, Double>> p = ask(it);
            if (p.isEmpty()) {
                return Optional.empty();
            }
            decide(it.id(), p.get()).ifPresent(out::add);
        }
        return Optional.of(out);
    }

    /** Từ ba xác suất ra đề xuất: nhóm nào từ 0,5 thì chọn; không nhóm nào thì không đề xuất. */
    static Optional<ProductAiClassifier.Suggestion> decide(long id, Map<ProductGroup, Double> probs) {
        EnumSet<ProductGroup> groups = EnumSet.noneOf(ProductGroup.class);
        double confidence = 1;
        for (ProductGroup g : QUESTIONS.keySet()) {
            Double p = probs.get(g);
            if (p == null) {
                return Optional.empty();
            }
            if (p >= 0.5) {
                groups.add(g);
            }
            confidence = Math.min(confidence, Math.max(p, 1 - p));
        }
        return groups.isEmpty() ? Optional.empty() : Optional.of(new ProductAiClassifier.Suggestion(id, groups, confidence));
    }

    private Optional<Map<ProductGroup, Double>> ask(ProductAiClassifier.Item it) {
        Map<String, Object> questions = new LinkedHashMap<>();
        QUESTIONS.forEach((g, text) -> questions.put(g.name(), Map.of("type", "noul", "instructions", text)));
        String state = "Tên sản phẩm: " + ProductAiClassifier.prepare(it.name())
                + (it.variation() == null || it.variation().isBlank() ? "" : "\nPhân loại hàng: " + ProductAiClassifier.prepare(it.variation()));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("state", state);
        body.put("questions", questions);
        try {
            HttpRequest req = HttpRequest.newBuilder(endpoint).timeout(timeout)
                    .header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                log.warn("Jev trả mã HTTP {}", res.statusCode());
                return Optional.empty();
            }
            return parse(res.body());
        } catch (IOException e) {
            log.warn("Jev lỗi kết nối: {}", e.getClass().getSimpleName());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Jev lỗi lạ: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    static Optional<Map<ProductGroup, Double>> parse(String raw) {
        try {
            JsonNode answers = JSON.readTree(raw).get("answers");
            if (answers == null || !answers.isObject()) {
                return Optional.empty();
            }
            Map<ProductGroup, Double> out = new LinkedHashMap<>();
            for (ProductGroup g : QUESTIONS.keySet()) {
                JsonNode a = answers.get(g.name());
                JsonNode p = a == null ? null : a.get("noul");
                if (p == null || !p.isNumber() || Double.isNaN(p.asDouble()) || p.asDouble() < 0 || p.asDouble() > 1) {
                    return Optional.empty();
                }
                out.put(g, p.asDouble());
            }
            return Optional.of(out);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
