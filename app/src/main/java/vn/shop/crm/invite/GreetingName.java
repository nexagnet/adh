package vn.shop.crm.invite;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Làm sạch tên khách trước khi điền vào chỗ {@code {ten}} của tin nhắn (báo cáo rà soát 15/12/2026, T6; chủ dự án duyệt 16/12).
 *
 * <p>Tên trong file đơn do bố mẹ hoặc khách tự gõ, nên hay có xưng hô sẵn ("Chị Thương" thành "bác Chị Thương"), chữ số ("L Hồng 66340")
 * hay ký hiệu. Quy tắc: bỏ xưng hô đứng đầu (chỉ khi sau nó còn tên); tên có chữ số, ký hiệu lạ, chỉ một chữ cái hoặc quá dài thì BỎ HẲN
 * tên (trả chuỗi rỗng, câu tin tự thành "Dạ em chào bác,"). Chỉ đổi chữ hiển thị trong tin, không sửa dữ liệu khách.
 */
public final class GreetingName {

    /** Xưng hô hay gặp ở đầu tên (viết thường, đã bỏ dấu). */
    private static final Set<String> HONORIFICS = Set.of(
            "anh", "a", "chi", "c", "em", "e", "co", "chu", "bac", "ong", "ba", "chau", "di", "cau", "mo", "thim",
            "mr", "mrs", "ms", "miss", "sis", "bro");
    private static final int MAX_WORDS = 5;
    private static final int MAX_LEN = 40;

    private GreetingName() {
    }

    /** Tên dùng để chào, hoặc chuỗi rỗng khi không nên dùng tên. */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String s = Normalizer.normalize(raw, Normalizer.Form.NFC).strip().replaceAll("\\s+", " ");
        if (s.isEmpty() || s.length() > MAX_LEN) {
            return "";
        }
        // Chỉ nhận chữ cái (có dấu), dấu cách, dấu chấm, gạch nối và nháy đơn; có chữ số hay ký hiệu khác thì bỏ tên.
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            boolean ok = Character.isLetter(cp) || cp == ' ' || cp == '.' || cp == '-' || cp == '\''
                    || Character.getType(cp) == Character.NON_SPACING_MARK;
            if (!ok) {
                return "";
            }
            i += Character.charCount(cp);
        }
        List<String> words = new ArrayList<>(Arrays.stream(s.split(" "))
                .map(w -> w.replaceAll("^[.'-]+|[.'-]+$", ""))
                .filter(w -> !w.isEmpty()).toList());
        while (words.size() > 1 && HONORIFICS.contains(fold(words.getFirst()))) {
            words.removeFirst();
        }
        if (words.isEmpty() || words.size() > MAX_WORDS) {
            return "";
        }
        String out = String.join(" ", words);
        if (out.codePointCount(0, out.length()) < 2) {
            return "";
        }
        return out;
    }

    /** Viết thường và bỏ dấu tiếng Việt để so xưng hô ("Chị" như "chi", "Bác" như "bac"). */
    static String fold(String w) {
        String n = Normalizer.normalize(w.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.replace('đ', 'd');
    }
}
