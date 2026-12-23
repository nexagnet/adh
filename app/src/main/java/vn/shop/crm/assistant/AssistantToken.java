package vn.shop.crm.assistant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.AppSettings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Token của trợ lý Claude trên PC (docs/PHAM-VI.md, ghi chú 23/12/2026). Mỗi lúc chỉ MỘT token, có hạn {@link #DAYS} ngày; tạo token mới thì
 * token cũ hết hiệu lực. adh chỉ lưu mã băm SHA-256 (token là 32 byte ngẫu nhiên nên không cần băm chậm), không lưu và không ghi log token gốc.
 */
@Service
public class AssistantToken {

    static final int DAYS = 90;
    static final String PREFIX = "adh_ro_";
    private static final String KEY = "assistant.token";

    /** Token đang có: mã băm và hạn dùng. */
    public record Info(String hash, Instant expiresAt) {
    }

    private final AppSettings settings;
    private final boolean enabled;
    private final Clock clock;

    @Autowired
    public AssistantToken(AppSettings settings, @Value("${app.assistant.enabled:false}") boolean enabled) {
        this(settings, enabled, Clock.systemUTC());
    }

    AssistantToken(AppSettings settings, boolean enabled, Clock clock) {
        this.settings = settings;
        this.enabled = enabled;
        this.clock = clock;
    }

    public boolean enabled() {
        return enabled;
    }

    /** Tạo token mới và trả về token gốc: chỉ có đúng một lần này để chép. */
    public String create(String by) {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        settings.set(KEY, hash(token) + "|" + clock.instant().plus(Duration.ofDays(DAYS)).getEpochSecond(), by);
        return token;
    }

    public void revoke(String by) {
        settings.set(KEY, "", by);
    }

    /** Token còn hạn, nếu có. Giá trị lưu sai khuôn thì coi như không có token. */
    public Optional<Info> current() {
        String[] parts = settings.get(KEY).orElse("").split("\\|");
        if (parts.length != 2 || !parts[0].matches("[0-9a-f]{64}") || !parts[1].matches("\\d{1,12}")) {
            return Optional.empty();
        }
        Instant expires = Instant.ofEpochSecond(Long.parseLong(parts[1]));
        return clock.instant().isBefore(expires) ? Optional.of(new Info(parts[0], expires)) : Optional.empty();
    }

    boolean matches(String token) {
        return enabled && token != null && token.startsWith(PREFIX) && current().filter(i -> MessageDigest.isEqual(
                i.hash().getBytes(StandardCharsets.US_ASCII), hash(token).getBytes(StandardCharsets.US_ASCII))).isPresent();
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Máy thiếu SHA-256", e);
        }
    }
}
