package vn.shop.crm.customers;

import vn.shop.crm.contact.ExchangeMarkers;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Một vận đơn là đơn đổi, gửi bù hay trả hàng (không phải lần mua mới) không. Rà soát 15/12/2026 (N4), chủ dự án duyệt 16/12/2026.
 *
 * <p>File đơn J&amp;T không có loại đơn, nên dựa vào chữ mẹ tự gõ ở tên hàng. Luật có sẵn chỉ nhận các chữ CÓ DẤU rõ nghĩa
 * ("đổi", "gửi bù", "trả hàng") hoặc cụm không dấu không nhầm được ("doi hang", "gui bu", "tra hang"). Không nhận "doi" trơn vì
 * "đôi" (một đôi găng) bỏ dấu cũng thành "doi". Cộng thêm các từ khóa chủ cửa hàng tự khai ở trang Đơn đổi
 * ({@link ExchangeMarkers}: mã đơn, tên hàng, trạng thái gốc).
 *
 * <p>Sai một chiều là chấp nhận được: nhận nhầm một đơn mua là đơn đổi thì khách bị đếm ít đi một lần mua (chặt hơn), không
 * bao giờ làm khách được mời thêm.
 */
public final class ExchangeRule {

    private static final Pattern BUILT_IN = Pattern.compile(
            "(?<![\\p{L}\\p{N}])(đổi|gửi bù|trả hàng|trả lại hàng|doi hang|gui bu|tra hang)(?![\\p{L}\\p{N}])");

    private ExchangeRule() {
    }

    /**
     * Mọi tín hiệu nhận đơn đổi lấy một lần cho cả lượt tính: từ khóa chủ cửa hàng khai, và các tên hàng mà kết quả AI (Jev) ĐÃ CÓ TÁC DỤNG ghi là
     * đơn đổi, gửi bù hay trả hàng (rà soát 15/12/2026, việc 8; AI thấy đơn đổi mà từ khóa không thì phải có người duyệt mới có tác dụng).
     */
    public record Signals(ExchangeMarkers.Markers markers, java.util.Set<String> aiExchangeGoods) {
        public static Signals of(ExchangeMarkers.Markers markers) {
            return new Signals(markers, java.util.Set.of());
        }
    }

    public static boolean detect(String goods, String orderRef, String rawStatus, Signals signals) {
        if (goods != null && signals != null && signals.aiExchangeGoods().contains(goods)) {
            return true;
        }
        return isExchange(goods, orderRef, rawStatus, signals == null ? null : signals.markers());
    }

    public static boolean isExchange(String goods, String orderRef, String rawStatus, ExchangeMarkers.Markers markers) {
        if (goods != null && BUILT_IN.matcher(normalize(goods)).find()) {
            return true;
        }
        if (markers == null || markers.isEmpty()) {
            return false;
        }
        return containsAny(orderRef, markers.orderRef()) || containsAny(goods, markers.goods())
                || containsAny(rawStatus, markers.status());
    }

    private static boolean containsAny(String text, List<String> words) {
        if (text == null || words.isEmpty()) {
            return false;
        }
        String t = text.toLowerCase(Locale.ROOT);
        return words.stream().anyMatch(t::contains);
    }

    /** Chữ thường, dạng dựng sẵn (NFC) để "đổi" gõ bằng dấu tổ hợp vẫn khớp, gộp khoảng trắng. */
    static String normalize(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
