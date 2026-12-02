package vn.shop.crm.jt;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Đường truyền tới J&T: ký, gửi {@code application/x-www-form-urlencoded}, đọc {@code {code,msg,data}}. Không chuyển hướng (khỏi gửi khóa sang nơi lạ),
 * không tự thử lại. Không bao giờ ghi khóa, nội dung gửi hay nhận vào log: chỉ ghi đường dẫn và mã trả về.
 */
final class JtClient {

    static final String LIVE_URL = "https://ylopenapi.jtexpress.vn/webopenplatformapi/api";
    static final String TEST_URL = "https://demoopenapi.jtexpress.vn/webopenplatformapi/api";

    private static final Logger log = LoggerFactory.getLogger(JtClient.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http;
    private final String base;
    private final String apiAccount;
    private final String privateKey;
    private final String customerCode;
    private final String passwordHash;
    private final Duration timeout;

    JtClient(JtProperties p) {
        this.base = baseUrl(p);
        this.apiAccount = p.apiAccount();
        this.privateKey = p.privateKey();
        this.customerCode = p.customerCode();
        this.passwordHash = JtSigner.passwordHash(p.password());
        this.timeout = Duration.ofSeconds(p.timeoutSeconds());
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    static String baseUrl(JtProperties p) {
        if (p.baseUrl().isBlank()) {
            return p.live() ? LIVE_URL : TEST_URL;
        }
        URI uri = URI.create(p.baseUrl().strip());
        if (!"localhost".equals(uri.getHost()) && !"127.0.0.1".equals(uri.getHost())) {
            // địa chỉ ghi đè chỉ để chạy thử trên máy: khóa J&T không bao giờ đi tới máy chủ khác
            throw new IllegalStateException("APP_JT_BASE_URL chỉ được là localhost (dùng cho test).");
        }
        return p.baseUrl().strip().replaceAll("/+$", "");
    }

    /** Gọi một đường dẫn; {@code customerCode} và {@code password} được thêm vào {@code bizContent}. */
    JtResult post(String path, Map<String, Object> business) {
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("customerCode", customerCode);
        biz.put("password", passwordHash);
        biz.putAll(business);
        String json = JSON.writeValueAsString(biz);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(timeout)
                    .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    .header("apiAccount", apiAccount)
                    .header("digest", JtSigner.digest(json, privateKey))
                    .header("timestamp", String.valueOf(System.currentTimeMillis()))
                    .POST(HttpRequest.BodyPublishers.ofString("bizContent=" + URLEncoder.encode(json, StandardCharsets.UTF_8)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("J&T {} trả HTTP {}", path, response.statusCode());
                return new JtResult.Unknown("J&T trả lỗi HTTP " + response.statusCode());
            }
            return parse(path, response.body());
        } catch (IOException e) {
            log.warn("J&T {} không gọi được: {}", path, e.getClass().getSimpleName());
            return new JtResult.Unknown("Không nối được J&T hoặc hết giờ chờ");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new JtResult.Unknown("Bị ngắt khi đang chờ J&T");
        }
    }

    private static JtResult parse(String path, String body) {
        try {
            JsonNode root = JSON.readTree(body);
            JsonNode code = root.get("code");
            if (code == null || code.isNull()) {
                return new JtResult.Unknown("J&T trả lời không đúng khuôn");
            }
            String c = code.asString();
            if ("1".equals(c)) {
                return new JtResult.Ok(root.get("data"));
            }
            log.info("J&T {} từ chối, mã {}", path, c.matches("\\d{1,12}") ? c : "lạ");
            JsonNode msg = root.get("msg");
            return new JtResult.Rejected(c, msg == null || msg.isNull() ? "" : msg.asString());
        } catch (RuntimeException e) {
            return new JtResult.Unknown("J&T trả lời không đọc được");
        }
    }
}
