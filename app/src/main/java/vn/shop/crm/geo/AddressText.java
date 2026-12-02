package vn.shop.crm.geo;

import java.text.Normalizer;
import java.util.Locale;

/** Chuẩn hóa chữ địa chỉ để so khớp: chữ thường, bỏ dấu tiếng Việt, ký tự không phải chữ/số thành dấu cách. */
final class AddressText {

    private AddressText() {
    }

    static String plain(String s) {
        String lower = s.toLowerCase(Locale.ROOT).replace('đ', 'd').replace('ð', 'd');
        String d = Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return d.replaceAll("[^a-z0-9]+", " ").strip();
    }

    /** Như {@link #plain} nhưng tách các cách viết tắt dính liền như "p12" và "x3" thành "p 12" và "x 3". */
    static String forMatching(String s) {
        return plain(s).replaceAll("\\b([px])(\\d+)\\b", "$1 $2");
    }

    static String[] tokens(String s) {
        String p = forMatching(s);
        return p.isEmpty() ? new String[0] : p.split(" ");
    }
}
