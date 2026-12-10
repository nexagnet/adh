package vn.shop.crm.geo;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Phần đuôi" của địa chỉ gửi cho Jev để đoán tỉnh: chỉ các cấp lớn (xã/huyện/tỉnh), BỎ số nhà, đường phố, ngõ, mọi chữ số,
 * số điện thoại và tên người. Không bao giờ gửi cả địa chỉ. Rỗng nghĩa là không đủ chữ để đoán (khi đó không gọi Jev).
 */
public final class ProvinceTail {

    static final int MAX_SEGMENTS = 3;
    static final int MAX_WORDS_NO_COMMA = 6;
    static final int MAX_LEN = 120;
    private static final Pattern STREET = Pattern.compile(
            "(?iu)(^|\\s)(số|so|đường|duong|phố|pho|ngõ|ngo|ngách|ngach|hẻm|hem|kiệt|kiet|tổ|to|căn hộ|can ho|tòa|toa|chung cư|chung cu|lô|lo|block|tầng|tang|phòng|phong)(\\s|$)");
    private static final Pattern DIGITS = Pattern.compile("[\\d]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private ProvinceTail() {
    }

    public static String of(String address) {
        if (address == null || address.isBlank() || address.length() > 1000) {
            return "";
        }
        String masked = vn.shop.crm.bot.PiiMasker.mask(address);
        List<String> kept = new ArrayList<>();
        String[] segments = masked.split("[,;\\n]");
        if (segments.length > 1) {
            for (int i = segments.length - 1; i >= 0 && kept.size() < MAX_SEGMENTS; i--) {
                String s = clean(segments[i]);
                if (s.isEmpty() || STREET.matcher(s).find()) {
                    continue;
                }
                kept.add(0, s);
            }
        } else {
            String s = clean(segments.length == 0 ? "" : segments[0]);
            String[] words = s.isEmpty() ? new String[0] : s.split(" ");
            int from = Math.max(0, words.length - MAX_WORDS_NO_COMMA);
            String tail = String.join(" ", java.util.Arrays.copyOfRange(words, from, words.length));
            if (!tail.isEmpty() && !STREET.matcher(tail).find()) {
                kept.add(tail);
            }
        }
        String out = String.join(", ", kept);
        if (out.length() > MAX_LEN) {
            out = out.substring(out.length() - MAX_LEN).strip();
        }
        return out.length() < 3 ? "" : out;
    }

    private static String clean(String s) {
        return SPACES.matcher(DIGITS.matcher(s.replace('[', ' ').replace(']', ' ')).replaceAll(" ")).replaceAll(" ").strip();
    }

    /** Mã băm của đuôi địa chỉ (để biết địa chỉ có đổi hay không mà không lưu chữ). Rỗng nếu không có đuôi. */
    public static String hash(String address) {
        String tail = of(address);
        if (tail.isEmpty()) {
            return "";
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(tail.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d, 0, 12);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
