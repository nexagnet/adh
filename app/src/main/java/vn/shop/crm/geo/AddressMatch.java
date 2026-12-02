package vn.shop.crm.geo;

import java.util.List;

/**
 * Kết quả so khớp một địa chỉ viết tay với danh mục hành chính. Chỉ {@link Status#MATCHED} là đủ chắc để tự điền;
 * các mức khác cần người chọn (danh sách thả xuống) hoặc hỏi lại khách.
 *
 * @param province   tỉnh mới tìm được (rỗng khi {@link Status#PROVINCE_NOT_FOUND})
 * @param ward       xã/phường tìm được, chỉ có khi {@link Status#MATCHED}
 * @param candidates các xã/phường còn lại khi {@link Status#WARD_AMBIGUOUS} (tối đa vài cái)
 * @param legacyName tỉnh trong địa chỉ là tỉnh cũ đã bị gộp hoặc đổi tên (ví dụ "Bình Dương" nay thuộc TP. Hồ Chí Minh)
 */
public record AddressMatch(Status status, AdminProvince province, AdminWard ward, List<AdminWard> candidates, boolean legacyName) {

    public enum Status {
        /** Biết tỉnh và đúng MỘT xã/phường: tự điền được. */
        MATCHED,
        /** Biết tỉnh, thấy nhiều xã/phường có thể đúng. Người chọn trong {@code candidates}. */
        WARD_AMBIGUOUS,
        /** Biết tỉnh nhưng không thấy tên xã/phường nào (hoặc tên xã cũ không còn trong danh mục). Người chọn xã trong tỉnh. */
        PROVINCE_ONLY,
        /** Không nhận ra tỉnh. */
        PROVINCE_NOT_FOUND
    }

    public boolean autoFillable() {
        return status == Status.MATCHED;
    }
}
