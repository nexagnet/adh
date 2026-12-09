package vn.shop.crm.products;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình AI cho "Nhóm hàng". {@code provider} là nhà cung cấp mặc định trên trang (APP_PRODUCT_AI_PROVIDER: {@code llm} = DeepSeek như mọi chỗ AI
 * khác, hoặc {@code jev}); trang vẫn cho chọn nhà cung cấp nào đang bật cho từng lần hỏi.
 *
 * <p>Jev dùng cấu hình chung ở {@code vn.shop.crm.ai.decision} ({@code APP_JEV_ENABLED}, {@code APP_JEV_API_KEY} hay {@code JEV_API_KEY}
 * trong .env, {@code APP_JEV_MODEL}, {@code APP_JEV_DAILY_LIMIT}); không còn biến khóa riêng cho nhóm hàng.
 */
@ConfigurationProperties(prefix = "app.product-ai")
public record ProductAiProperties(@DefaultValue("llm") String provider) {
}
