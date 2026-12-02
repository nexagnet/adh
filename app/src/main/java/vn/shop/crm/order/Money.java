package vn.shop.crm.order;

import vn.shop.crm.common.ImportException;

import java.text.NumberFormat;
import java.util.Locale;

/** Số tiền đồng (số nguyên). Nhận cách người Việt hay gõ: "250000", "250.000", "250,000", "250 000". */
public final class Money {

    private static final Locale VI = Locale.of("vi", "VN");

    private Money() {
    }

    /** Rỗng trả {@code null}; chữ lạ hoặc ngoài [{@code min}, {@code max}] thì báo lỗi tiếng Việt kèm tên ô. */
    public static Integer parse(String text, String field, int min, int max) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.strip();
        // chỉ chấp nhận dấu ngăn nghìn đúng chỗ, để "25.5" hay "1,2" không bị đọc thành số khác
        if (!t.matches("\\d{1,9}|\\d{1,3}([.,\\s]\\d{3}){1,2}")) {
            throw new ImportException(field + " phải là số tiền đồng, ví dụ 250000 hoặc 250.000.");
        }
        long v = Long.parseLong(t.replaceAll("[.,\\s]", ""));
        if (v < min || v > max) {
            throw new ImportException(field + " phải từ " + format(min) + " đến " + format(max) + " đồng.");
        }
        return (int) v;
    }

    /** "250.000" */
    public static String format(long amount) {
        return NumberFormat.getIntegerInstance(VI).format(amount);
    }
}
