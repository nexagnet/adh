package vn.shop.crm.ai.decision;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình Jev (TypeSafe AI, {@code POST /v1/systemone}). MẶC ĐỊNH TẮT: không đặt gì thì không có lệnh gọi nào ra ngoài.
 * Khóa API CHỈ qua biến môi trường (APP_JEV_API_KEY): không ghi vào repo, log hay trang quản trị.
 */
@ConfigurationProperties(prefix = "app.jev")
public record JevProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String apiKey,
        /* Phiên bản GHIM (rỗng = mặc định theo loại khóa: jev-1.14.0 qua TypeSafe, typesafe/jev-1.14 qua OpenRouter). Không cho dùng bí danh (jev-latest):
           xác suất đổi theo phiên bản nên ngưỡng phải chỉnh lại mỗi lần đổi. */
        @DefaultValue("") String model,
        /* Rỗng = tự chọn theo khóa: khóa OpenRouter (sk-or-...) gọi https://openrouter.ai/api/alpha/decisions, khóa TypeSafe gọi https://api.typesafe.ai/v1/systemone.
           Nếu đặt thì là địa chỉ GỐC và đường /v1/systemone được nối thêm. */
        @DefaultValue("") String baseUrl,
        /* Trần số lượt gọi mỗi ngày (giờ Việt Nam). Một tin khách = một lượt. Hết thì Jev im lặng và hệ thống chạy y như khi không có Jev. */
        @DefaultValue("3000") int dailyLimit,
        @DefaultValue("5") int timeoutSeconds,
        /* Người đọc thứ hai cho tin đến: OFF (không gọi), SHADOW (chỉ ghi để so với DeepSeek, không đổi hành vi), TIGHTEN (chỉ được làm chặt hơn). */
        @DefaultValue("OFF") String inboxMode,
        /* Ở chế độ TIGHTEN: xác suất "khách muốn ngừng nhận tin" từ mức này thì tạm dừng khách và báo người (DeepSeek không nhận ra từ chối). */
        @DefaultValue("0.9") double stopThreshold,
        /* Xác suất "nhắc nguy cơ an toàn (pin nóng, phồng, khét...)" từ mức này thì chuyển người thật, không để trợ lý trả lời. */
        @DefaultValue("0.9") double safetyThreshold) {

    /** jev-1.14.0 (TypeSafe) hoặc typesafe/jev-1.14 (OpenRouter chỉ có số phiên bản phụ). Bí danh như jev-latest không khớp. */
    public static final java.util.regex.Pattern PINNED = java.util.regex.Pattern.compile("(typesafe/)?jev-\\d+\\.\\d+(\\.\\d+)?");

    public JevProperties {
        dailyLimit = Math.max(0, Math.min(dailyLimit, 20000));
        timeoutSeconds = Math.max(2, Math.min(timeoutSeconds, 15));
        stopThreshold = Math.max(0.5, Math.min(stopThreshold, 1));
        safetyThreshold = Math.max(0.5, Math.min(safetyThreshold, 1));
    }

    public enum InboxMode { OFF, SHADOW, TIGHTEN }

    /** Giá trị lạ hoặc rỗng thì coi là OFF (thất bại về phía không làm gì). */
    public InboxMode inbox() {
        try {
            return InboxMode.valueOf(inboxMode == null ? "OFF" : inboxMode.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return InboxMode.OFF;
        }
    }

    public boolean viaOpenRouter() {
        return apiKey != null && apiKey.startsWith("sk-or-");
    }

    public String resolvedModel() {
        if (model != null && !model.isBlank()) {
            return model.strip();
        }
        return viaOpenRouter() ? "typesafe/jev-1.14" : "jev-1.14.0";
    }

    /** Địa chỉ đầy đủ của lệnh gọi quyết định. */
    public String resolvedUrl() {
        if (baseUrl != null && !baseUrl.isBlank()) {
            String b = baseUrl.strip();
            return (b.endsWith("/") ? b.substring(0, b.length() - 1) : b) + "/v1/systemone";
        }
        return viaOpenRouter() ? "https://openrouter.ai/api/alpha/decisions" : "https://api.typesafe.ai/v1/systemone";
    }
}
