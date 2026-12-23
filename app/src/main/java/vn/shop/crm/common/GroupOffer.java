package vn.shop.crm.common;

import org.springframework.stereotype.Service;
import vn.shop.crm.invite.FollowupValidator;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mức ưu đãi khi mua qua nhóm: MỘT chỗ duy nhất cho mọi nơi nhắc tới nó (chủ shop yêu cầu 23/12/2026: "cái giảm giá đó sẽ thay đổi theo tin nhắn
 * riêng mời khách vào nhóm luôn"). Tin mời, tin chào nhóm và bảng thông tin của trợ lý AI viết chỗ điền {@code {uu_dai}}; trang Hiệu quả dùng cùng con
 * số để tính lời lỗ. Hai khóa cài đặt giữ tên cũ {@code performance.*} để giá trị đang lưu không mất.
 */
@Service
public class GroupOffer {

    public static final String KEY_DISCOUNT = "performance.group_discount_percent";
    public static final String KEY_FREE_SHIP = "performance.free_ship";
    /** Chỗ điền, đã bỏ dấu: {uu_dai}, {ưu đãi}, { Ưu_Đãi }... đều được, cùng luật với các chỗ điền khác của tin mời. */
    public static final String SLOT_KEY = "uu_dai";
    public static final BigDecimal DEFAULT_DISCOUNT = BigDecimal.TEN;
    public static final int MAX_DISCOUNT = 90;

    private static final Pattern SLOT = Pattern.compile("\\{\\s*([^{}\\n]{1,40}?)\\s*}");

    private final AppSettings settings;

    public GroupOffer(AppSettings settings) {
        this.settings = settings;
    }

    /** Phần trăm giảm so với TikTok; chưa đặt hoặc giá trị lưu hỏng thì dùng mặc định. */
    public BigDecimal discountPercent() {
        return settings.get(KEY_DISCOUNT).filter(v -> !v.isBlank()).flatMap(GroupOffer::number).orElse(DEFAULT_DISCOUNT);
    }

    public boolean freeShip() {
        return settings.get(KEY_FREE_SHIP).map("true"::equals).orElse(true);
    }

    /** Lưu mức mới. Ai gọi phải kiểm phần trăm từ 0 đến {@value #MAX_DISCOUNT} trước. */
    public void save(BigDecimal percent, boolean freeShip, String by) {
        if (percent.signum() < 0 || percent.compareTo(BigDecimal.valueOf(MAX_DISCOUNT)) > 0) {
            throw new ImportException("Ưu đãi phải từ 0 đến " + MAX_DISCOUNT + " (%).");
        }
        settings.set(KEY_DISCOUNT, percent.toPlainString(), by);
        settings.set(KEY_FREE_SHIP, String.valueOf(freeShip), by);
    }

    /** Câu chữ của mức đang đặt, đọc được ngay sau chữ "được": "giảm 10% so với TikTok, miễn ship". */
    public String phrase() {
        return phrase(discountPercent(), freeShip());
    }

    public static String phrase(BigDecimal percent, boolean freeShip) {
        if (percent.signum() <= 0) {
            return freeShip ? "miễn ship" : "ưu đãi riêng";
        }
        return "giảm " + percentText(percent) + "% so với TikTok" + (freeShip ? ", miễn ship" : "");
    }

    /** 10.0 thành "10", 12.5 thành "12,5". */
    public static String percentText(BigDecimal percent) {
        return percent.signum() == 0 ? "0" : percent.stripTrailingZeros().toPlainString().replace('.', ',');
    }

    /** Thay mọi {uu_dai} bằng mức đang đặt; chỗ điền khác giữ nguyên. */
    public String fill(String text) {
        return usesSlot(text) ? fill(text, phrase()) : text;
    }

    private static String fill(String text, String phrase) {
        Matcher m = SLOT.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(isSlot(m.group(1)) ? phrase : m.group()));
        }
        return m.appendTail(out).toString();
    }

    public static boolean usesSlot(String text) {
        if (text == null) {
            return false;
        }
        Matcher m = SLOT.matcher(text);
        while (m.find()) {
            if (isSlot(m.group(1))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSlot(String raw) {
        return FollowupValidator.fold(raw).replace(' ', '_').equals(SLOT_KEY);
    }

    private static Optional<BigDecimal> number(String v) {
        try {
            return Optional.of(new BigDecimal(v.strip()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
