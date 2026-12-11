package vn.shop.crm.products;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vn.shop.crm.ai.AiGate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** "Thông tin hàng cho AI" trên đường DeepSeek: đứng trước khung dữ liệu cần xếp, chưa nạp thì không gửi gì thêm. */
class ProductAiClassifierTest {

    private static final List<ProductAiClassifier.Item> ITEMS = List.of(new ProductAiClassifier.Item(1, "bo mau", null));

    private static String sentUserMessage(String info) {
        AiGate ai = mock(AiGate.class);
        ProductCatalog catalog = mock(ProductCatalog.class);
        when(catalog.text()).thenReturn(info);
        when(ai.ask(anyString(), anyString(), anyBoolean())).thenReturn(Optional.empty());
        new ProductAiClassifier(ai, catalog).classify(ITEMS);
        ArgumentCaptor<String> user = ArgumentCaptor.forClass(String.class);
        verify(ai).ask(anyString(), user.capture(), anyBoolean());
        return user.getValue();
    }

    @Test
    void daNapThiGuiKemTruocDanhSach() {
        assertThat(sentUserMessage("Bộ mẫu gồm pin và quạt."))
                .containsSubsequence("Danh mục hàng của cửa hàng:", "Bộ mẫu gồm pin và quạt.", "<<<", "bo mau", ">>>");
    }

    @Test
    void chuaNapThiNhuCu() {
        assertThat(sentUserMessage("")).startsWith("Danh sách sản phẩm:\n<<<");
    }
}
