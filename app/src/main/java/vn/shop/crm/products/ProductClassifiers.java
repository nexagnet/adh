package vn.shop.crm.products;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Các nhà cung cấp AI đề xuất nhóm hàng đang có (theo tên) và nhà cung cấp mặc định. Xem {@link ProductClassifierBackend}. */
public class ProductClassifiers {

    private final Map<String, ProductClassifierBackend> all;
    private final String defaultName;

    public ProductClassifiers(Map<String, ProductClassifierBackend> all, String defaultName) {
        this.all = Map.copyOf(all);
        this.defaultName = all.containsKey(defaultName) ? defaultName : "llm";
    }

    /** Nhà cung cấp theo tên; không có tên hoặc tên lạ thì lấy mặc định. */
    public ProductClassifierBackend get(String name) {
        ProductClassifierBackend b = name == null ? null : all.get(name);
        return b != null ? b : all.get(defaultName);
    }

    public String defaultName() {
        return defaultName;
    }

    /** Tên các nhà cung cấp đang bật (có khóa và công tắc), mặc định đứng đầu. */
    public List<String> enabledNames() {
        List<String> out = new ArrayList<>();
        if (all.get(defaultName).enabled()) {
            out.add(defaultName);
        }
        all.forEach((n, b) -> {
            if (b.enabled() && !n.equals(defaultName)) {
                out.add(n);
            }
        });
        return out;
    }

    public boolean anyEnabled() {
        return !enabledNames().isEmpty();
    }

    public Optional<ProductClassifierBackend> enabled(String name) {
        return Optional.ofNullable(all.get(name == null ? defaultName : name)).filter(ProductClassifierBackend::enabled);
    }
}
