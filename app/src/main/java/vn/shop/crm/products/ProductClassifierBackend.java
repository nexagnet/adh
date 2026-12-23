package vn.shop.crm.products;

import java.util.List;
import java.util.Optional;

/**
 * Nhà cung cấp AI cho việc đề xuất nhóm hàng của tên sản phẩm. Thay được bằng cấu hình {@code app.product-ai.provider} ({@code llm} mặc định =
 * DeepSeek qua {@code AiGate} như mọi chỗ gọi AI khác; {@code jev} = mô hình quyết định Jev của TypeSafe AI). Mọi nhà cung cấp chỉ nhận tên
 * sản phẩm và phân loại hàng của shop, không bao giờ nhận dữ liệu của khách.
 */
public interface ProductClassifierBackend {

    /** Tên ngắn lưu cùng đề xuất để so sánh các nhà cung cấp. */
    String name();

    boolean enabled();

    /** Tên kèm phiên bản mô hình: đổi phiên bản thì điểm chấm theo bộ tên hàng mẫu hết hiệu lực. */
    default String version() {
        return name();
    }

    /** Đề xuất cho một lô (tối đa {@link ProductAiClassifier#BATCH} mục). Rỗng nếu tắt, hết trần hoặc lỗi. */
    Optional<List<ProductAiClassifier.Suggestion>> classify(List<ProductAiClassifier.Item> items);

    /** Bọc bộ phân loại dùng mô hình ngôn ngữ chung của repo ({@code AiGate}). */
    static ProductClassifierBackend of(ProductAiClassifier llm) {
        return of(llm, "");
    }

    static ProductClassifierBackend of(ProductAiClassifier llm, String model) {
        return new ProductClassifierBackend() {
            @Override
            public String name() {
                return "llm";
            }

            @Override
            public boolean enabled() {
                return llm.enabled();
            }

            @Override
            public String version() {
                return "llm " + model;
            }

            @Override
            public Optional<List<ProductAiClassifier.Suggestion>> classify(List<ProductAiClassifier.Item> items) {
                return llm.classify(items);
            }
        };
    }
}
