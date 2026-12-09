package vn.shop.crm.ai.decision;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.regex.Pattern;

/**
 * Cấu hình mô hình quyết định Jev (TypeSafe AI). MẶC ĐỊNH TẮT. Khóa chỉ đi qua biến môi trường (APP_JEV_API_KEY),
 * không vào repo, log hay trang quản trị. Phiên bản mô hình PHẢI ghim (ví dụ {@code jev-1.14.0}), không dùng {@code jev-latest}:
 * xác suất của mỗi phiên bản khác nhau nên đổi bản là phải chỉnh lại ngưỡng.
 */
@ConfigurationProperties(prefix = "app.jev")
public record JevProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String apiKey,
        /* Tên mô hình đã ghim phiên bản (APP_JEV_MODEL); không có mặc định để khỏi đoán. */
        @DefaultValue("") String model,
        @DefaultValue("https://api.typesafe.ai") String baseUrl,
        /* Trần lượt gọi mỗi ngày (giờ Việt Nam), tính chung mọi việc dùng Jev. Hết thì Jev im lặng, việc rơi về cách cũ. */
        @DefaultValue("500") int dailyLimit,
        @DefaultValue("10") int timeoutSeconds) {

    /** Chỉ nhận tên có số phiên bản đầy đủ, ví dụ jev-1.13.0 hay jev-1.14.0. */
    static final Pattern PINNED = Pattern.compile("jev-\\d+\\.\\d+\\.\\d+");

    public JevProperties {
        dailyLimit = Math.max(0, Math.min(dailyLimit, 5000));
        timeoutSeconds = Math.max(2, Math.min(timeoutSeconds, 30));
    }

    public static boolean pinned(String model) {
        return model != null && PINNED.matcher(model).matches();
    }
}
