package vn.shop.crm.products;

/**
 * Tóm tắt các dòng hàng của cửa hàng, gửi kèm cho AI để nó hiểu tên hàng gõ tắt hay đơn tùy chỉnh không có trên TikTok
 * (ví dụ "bộ gifv", "2 rằn ri L"). Rút từ danh sách sản phẩm công khai trên TikTok Shop (12/2026): chỉ có loại hàng,
 * không có giá, tồn kho hay dữ liệu khách. Shop thêm dòng hàng mới thì cập nhật ở đây.
 */
final class ShopCatalog {

    static final String HINTS = """
            Áo điều hòa: áo gắn quạt làm mát, màu rằn ri, xanh rêu, xanh than, ghi đậm; cỡ S, M, L, XL, 2XL, 3XL. \
            Ghi màu hoặc cỡ chữ kèm số lượng áo (ví dụ "2 rằn ri L") là mua áo.
            Dòng pin và quạt: Gifv 12V; Akita 18V và 21V; Japan 18V và 25V; pin trắng 37V (98000mAh).
            "Bộ phụ kiện" (hay "bộ" kèm tên dòng, không ghi áo) gồm pin, đôi quạt, sạc, dây: thuộc cả nhóm pin và nhóm phụ kiện.
            "Combo 1 áo" hoặc "2 áo và bộ phụ kiện": có cả áo, pin và phụ kiện.
            Phụ kiện bán lẻ (không có pin): đôi quạt 3 cánh hoặc 9 cánh, quạt 5V, dây kết nối đầu tròn hoặc chân vuông, sạc.
            "Pin và sạc" bán lẻ thuộc nhóm pin.
            Shop còn bán hàng khác, không phải áo điều hòa: quần âu nam (cỡ số 28, 29, 30), tất, móc khóa.""";

    private ShopCatalog() {
    }
}
