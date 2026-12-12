package vn.shop.crm.products;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Chi tiết đọc thẳng từ chữ tên hàng bố mẹ gõ, KHÔNG dùng AI: số lượng, cỡ, màu, loại pin, món có nhắc và món ghi "không", đổi hàng, và khóa
 * gom cụm (các cách gõ chỉ khác số lượng, cỡ, màu thì chung một cụm). Kèm bộ đọc phần "MẪU CHUẨN" trong "Thông tin hàng cho AI".
 */
public record GoodsFacts(Integer qty, String size, String color, Integer volt, List<String> parts, List<String> without,
                         boolean exchange, String cluster) {

    /** Một mẫu chuẩn: mã (M01...), tên và các món có trong mẫu (có thể rỗng nếu chưa ghi). */
    public record Model(String code, String name, List<String> parts) {
    }

    private static final int FLAGS = Pattern.UNICODE_CHARACTER_CLASS;
    private static final Pattern QTY = Pattern.compile("^\\s*(\\d{1,2})\\s*x\\b", FLAGS);
    private static final Pattern SHIRTS = Pattern.compile("\\b(\\d{1,2})\\s*(?:áo|ao)\\b", FLAGS);
    private static final Pattern SIZE = Pattern.compile("\\b(xxxl|xxl|3xl|2xl|xl|s|m|l)\\b", FLAGS);
    private static final Pattern COLOR = Pattern.compile("\\b(rằn ri|ran ri|xanh rêu|xanh reu|xanh than|ghi đậm|ghi dam|ghi)\\b", FLAGS);
    private static final Pattern VOLT = Pattern.compile(
            "(?<!\\d)(12|18|21|25|37)\\s*v\\b|\\b(?:pin|pk|bộ|quạt|dh)\\s*(12|18|21|25|37)(?!\\d)", FLAGS);
    private static final Pattern EXCHANGE = Pattern.compile("\\bđổi\\b", FLAGS);
    private static final Pattern MODEL_LINE = Pattern.compile("^-\\s*(M\\d{1,3})\\s*\\|\\s*([^|]+?)\\s*(?:\\|\\s*(.*))?$");
    private static final Map<String, Pattern> PARTS = new LinkedHashMap<>();
    private static final Map<String, Pattern> WITHOUT = new LinkedHashMap<>();

    static {
        Map<String, String> words = new LinkedHashMap<>();
        words.put("áo", "áo|ao");
        words.put("pin", "pin");
        words.put("quạt", "quạt|quat");
        words.put("sạc", "sạc|sac");
        words.put("dây", "dây|day");
        words.forEach((name, alt) -> {
            PARTS.put(name, Pattern.compile("\\b(?:" + alt + ")\\b", FLAGS));
            WITHOUT.put(name, Pattern.compile("\\b(?:không|ko|k)\\s+(?:có\\s+|kèm\\s+)?(?:" + alt + ")\\b", FLAGS));
        });
        PARTS.put("phụ kiện", Pattern.compile("\\b(?:pk|phụ kiện|phu kien)\\b", FLAGS));
    }

    public static GoodsFacts parse(String goods) {
        String t = Normalizer.normalize(goods == null ? "" : goods, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
        Integer qty = number(SHIRTS, t);
        if (qty == null) {
            qty = number(QTY, t);
        }
        Matcher s = SIZE.matcher(t);
        String size = s.find() ? s.group(1).replace("xxxl", "3xl").replace("xxl", "2xl").toUpperCase(Locale.ROOT) : null;
        Matcher c = COLOR.matcher(t);
        String color = c.find() ? c.group(1).replace("ran ri", "rằn ri").replace("reu", "rêu").replace("dam", "đậm") : null;
        Matcher v = VOLT.matcher(t);
        Integer volt = v.find() ? Integer.valueOf(v.group(1) != null ? v.group(1) : v.group(2)) : null;
        List<String> without = new ArrayList<>();
        WITHOUT.forEach((name, p) -> {
            if (p.matcher(t).find()) {
                without.add(name);
            }
        });
        List<String> parts = new ArrayList<>();
        PARTS.forEach((name, p) -> {
            if (!without.contains(name) && p.matcher(t).find()) {
                parts.add(name);
            }
        });
        return new GoodsFacts(qty, size, color, volt, List.copyOf(parts), List.copyOf(without), EXCHANGE.matcher(t).find(), cluster(t));
    }

    private static Integer number(Pattern p, String t) {
        Matcher m = p.matcher(t);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static String cluster(String t) {
        String k = QTY.matcher(t).replaceFirst("");
        k = SHIRTS.matcher(k).replaceAll("áo");
        k = SIZE.matcher(COLOR.matcher(k).replaceAll(" ")).replaceAll(" ");
        k = k.replaceAll("(?<!\\d)(12|18|21|25|37)\\s*v(?![\\p{L}])", "$1").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
        return k.isEmpty() ? t : k;
    }

    /** Phần "MẪU CHUẨN": các dòng {@code - M01 | tên mẫu | áo, pin} ngay sau dòng tiêu đề; hết phần khi gặp dòng khác không rỗng. */
    public static List<Model> models(String catalog) {
        Map<String, Model> out = new LinkedHashMap<>();
        boolean inside = false;
        for (String raw : (catalog == null ? "" : catalog).split("\n")) {
            String line = Normalizer.normalize(raw, Normalizer.Form.NFC).strip();
            if (line.toUpperCase(Locale.ROOT).startsWith("MẪU CHUẨN")) {
                inside = true;
                continue;
            }
            if (!inside || line.isEmpty()) {
                continue;
            }
            Matcher m = MODEL_LINE.matcher(line);
            if (!m.matches()) {
                break;
            }
            Set<String> parts = new LinkedHashSet<>();
            if (m.group(3) != null) {
                for (String p : m.group(3).toLowerCase(Locale.ROOT).split(",")) {
                    if (!p.isBlank()) {
                        parts.add(p.strip());
                    }
                }
            }
            out.putIfAbsent(m.group(1), new Model(m.group(1), m.group(2), List.copyOf(parts)));
            if (out.size() >= 100) {
                break;
            }
        }
        return List.copyOf(out.values());
    }
}
