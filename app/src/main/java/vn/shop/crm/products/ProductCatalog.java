package vn.shop.crm.products;

import org.springframework.stereotype.Service;
import vn.shop.crm.bot.PiiMasker;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;

/**
 * "Thông tin hàng cho AI": chữ chủ shop dán ở trang "Nhóm hàng" (danh mục sản phẩm, chữ viết tắt), gửi kèm cho AI để nó hiểu tên hàng gõ tắt
 * hay đơn tùy chỉnh không có trên TikTok. Lưu trong {@code app_setting}, không nằm trong mã nguồn. Chỉ chứa thông tin sản phẩm: có số điện thoại,
 * email hay dãy số dài thì không lưu.
 */
@Service
public class ProductCatalog {

    static final String KEY = "product.catalog";
    public static final int MAX_CHARS = 20_000;

    private final AppSettings settings;

    public ProductCatalog(AppSettings settings) {
        this.settings = settings;
    }

    /** Chữ đang lưu; rỗng nếu chưa nạp. */
    public String text() {
        return settings.get(KEY).orElse("");
    }

    public void save(String text, String by) {
        String t = text == null ? "" : text.replace("\r\n", "\n").replace("<<<", " ").replace(">>>", " ").strip();
        if (t.length() > MAX_CHARS) {
            throw new ImportException("Thông tin hàng dài quá " + MAX_CHARS + " ký tự, hãy rút gọn.");
        }
        if (PiiMasker.containsPii(t)) {
            throw new ImportException("Thông tin hàng có số điện thoại, email hoặc dãy số dài (từ 8 chữ số). Hãy bỏ đi rồi lưu lại.");
        }
        settings.set(KEY, t, by);
    }
}
