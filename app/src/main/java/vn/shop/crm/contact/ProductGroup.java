package vn.shop.crm.contact;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Nhóm hàng của một dòng "tên hàng" (chữ tự do từ file đơn), chỉ để ĐẾM và LỌC khách khi đề xuất chiến dịch. Phân loại GẦN ĐÚNG theo ít từ khóa:
 * cửa hàng bán chủ yếu áo điều hòa và phụ kiện, trong đó có pin. Một dòng có thể thuộc nhiều nhóm (ví dụ "áo điều hòa kèm pin").
 * Không có tên hàng thì là {@link #CHUA_RO}. Không bao giờ đưa tên hàng ra ngoài: chỉ số lượng theo nhóm.
 */
public enum ProductGroup {
    AO_DIEU_HOA("Áo điều hòa"),
    PIN("Pin"),
    PHU_KIEN_KHAC("Phụ kiện khác"),
    /** Hàng không phải áo, pin hay phụ kiện (ví dụ quần, váy, giày). Thêm 16/12/2026 theo rà soát 15/12, việc 7. */
    HANG_KHAC("Hàng khác"),
    CHUA_RO("Chưa rõ tên hàng");

    private final String label;

    ProductGroup(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Nhóm có thể dùng để lọc khách khi tạo chiến dịch (khách chưa rõ tên hàng thì không lọc được). */
    public boolean filterable() {
        return this != CHUA_RO;
    }

    /*
     * Từ khóa chỉ là đường dự phòng (Jev đọc tên hàng là chính). Sửa 16/12/2026 theo câu trả lời của chủ cửa hàng (rà soát 15/12, việc 7), trên chữ đã bỏ
     * dấu và viết thường:
     *  - "phụ kiện điều hòa", "pk điều hòa", "pk đh": bộ phụ kiện có pin nên là Pin (không phải Áo);
     *  - "mah", "3.7v"/"37v", "pk 37": là pin;
     *  - "dh"/"đh" đứng riêng là viết tắt của áo điều hòa; "điều hòa" đứng riêng KHÔNG còn là áo;
     *  - không phải áo, pin: quần, váy, giày, dép, tất là Hàng khác; còn lại vẫn là Phụ kiện khác như trước.
     */
    private static final Pattern KIT = Pattern.compile("(?<![a-z0-9])(phu kien|pk) ?(ao )?(dieu hoa|dh)(?![a-z0-9])");
    private static final Pattern SHIRT = Pattern.compile("(?<![a-z0-9])(ao|quan ao|dh)(?![a-z0-9])");
    private static final Pattern BATTERY = Pattern.compile(
            "(?<![a-z0-9])(pin|battery|batteries|pk ?37)(?![a-z0-9])|(?<![a-z])\\d*(?:[.,]\\d+)? ?mah(?![a-z])|(?<![a-z0-9.,])3[.,]?7 ?v(?![a-z0-9])");
    private static final Pattern OTHER_GOODS = Pattern.compile("(?<![a-z0-9])(quan|vay|giay|dep|tat)(?![a-z0-9])");

    /** Các nhóm của một dòng tên hàng (không bao giờ rỗng). */
    public static Set<ProductGroup> of(String goods) {
        if (goods == null || goods.isBlank()) {
            return EnumSet.of(CHUA_RO);
        }
        String f = fold(goods);
        EnumSet<ProductGroup> out = EnumSet.noneOf(ProductGroup.class);
        java.util.regex.Matcher kit = KIT.matcher(f);
        if (kit.find()) {
            out.add(PIN);
            f = kit.replaceAll(" "); // "pk đh" không còn bị đọc thành áo ở bước dưới
        }
        if (SHIRT.matcher(f).find()) {
            out.add(AO_DIEU_HOA);
        }
        if (BATTERY.matcher(f).find()) {
            out.add(PIN);
        }
        if (out.isEmpty()) {
            out.add(OTHER_GOODS.matcher(f).find() ? HANG_KHAC : PHU_KIEN_KHAC);
        }
        return out;
    }
    /**
     * Nhóm của một vận đơn: nếu đã có nhóm được DUYỆT từ sản phẩm TikTok (tên các nhóm, bỏ qua tên lạ) thì dùng đúng các nhóm đó,
     * không thì phân theo từ khóa trên tên hàng ({@link #of(String)}).
     */
    public static Set<ProductGroup> of(String goods, String[] assigned) {
        if (assigned != null && assigned.length > 0) {
            EnumSet<ProductGroup> out = EnumSet.noneOf(ProductGroup.class);
            for (String a : assigned) {
                try {
                    out.add(valueOf(a));
                } catch (IllegalArgumentException | NullPointerException ignored) {
                    // tên lạ thì bỏ qua
                }
            }
            if (!out.isEmpty()) {
                return out;
            }
        }
        return of(goods);
    }

    public static String fold(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT).replace('đ', 'd').replaceAll("\\s+", " ");
    }
}
