package vn.shop.crm.products;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình AI cho "Nhóm hàng". {@code provider} là nhà cung cấp mặc định trên trang (APP_PRODUCT_AI_PROVIDER: {@code llm} = DeepSeek như mọi chỗ AI
 * khác, hoặc {@code jev}); trang vẫn cho chọn nhà cung cấp nào đang bật cho từng lần hỏi. Khóa Jev CHỈ đi qua biến môi trường
 * (APP_PRODUCT_AI_JEV_API_KEY, compose lấy từ JEV_API_KEY): không ghi vào repo, log hay trang quản trị. Không có khóa thì Jev coi như tắt.
 *
 * <p>Khóa của TypeSafe (console.typesafe.ai) gọi thẳng {@code https://api.typesafe.ai/v1/systemone} với mô hình {@code jev-latest}; khóa
 * OpenRouter (bắt đầu bằng {@code sk-or-}) gọi {@code https://openrouter.ai/api/alpha/decisions} với {@code typesafe/jev-1.14}. Để trống
 * địa chỉ và tên mô hình thì tự chọn theo loại khóa; đặt tay thì đè.
 */
@ConfigurationProperties(prefix = "app.product-ai")
public record ProductAiProperties(
        @DefaultValue("llm") String provider,
        @DefaultValue("") String jevApiKey,
        @DefaultValue("") String jevUrl,
        @DefaultValue("") String jevModel,
        @DefaultValue("15") int jevTimeoutSeconds) {

    public ProductAiProperties {
        jevTimeoutSeconds = Math.max(2, Math.min(jevTimeoutSeconds, 30));
    }

    boolean jevViaOpenRouter() {
        return jevApiKey.startsWith("sk-or-");
    }

    String resolvedJevUrl() {
        if (!jevUrl.isBlank()) {
            return jevUrl.strip();
        }
        return jevViaOpenRouter() ? "https://openrouter.ai/api/alpha/decisions" : "https://api.typesafe.ai/v1/systemone";
    }

    String resolvedJevModel() {
        if (!jevModel.isBlank()) {
            return jevModel.strip();
        }
        return jevViaOpenRouter() ? "typesafe/jev-1.14" : "jev-latest";
    }
}
