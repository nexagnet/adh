package vn.shop.crm.jt;

import java.util.List;

/**
 * Nội dung một vận đơn gửi J&T. Địa chỉ theo danh mục hành chính quốc gia ({@code selfAddress=1}), hai cấp nên không có quận huyện.
 *
 * @param ref        mã đơn của adh ({@code txlogisticId}); J&T chặn trùng
 * @param goodsValue giá trị hàng (đồng); {@code codAmount} tiền thu hộ
 */
public record JtParcel(String ref, Party sender, Party receiver, int goodsValue, int codAmount, int weightGram, String remark,
                       List<Item> items) {

    /** {@code phone} dạng trong nước "0912345678"; {@code province} tên không có "Tỉnh/Thành phố"; {@code ward} tên đầy đủ. */
    public record Party(String name, String phone, String province, String ward, String address) {
    }

    public record Item(String name, int quantity, int unitPrice) {
    }
}
