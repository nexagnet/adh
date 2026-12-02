package vn.shop.crm.order;

public enum OrderStatus {
    NHAP("Đơn nháp"),
    DANG_TAO("Đang tạo trên J&T"),
    DA_TAO("Đã tạo trên J&T"),
    /** Không biết J&T đã nhận chưa: không tự gọi lại, kiểm trước rồi người mới được thử lại. */
    CHUA_RO("Chưa rõ J&T đã tạo chưa"),
    LOI("J&T không nhận"),
    HUY("Đã hủy");

    private final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Còn sửa được nội dung đơn (chưa gửi J&T, hoặc J&T đã từ chối rõ ràng). */
    public boolean editable() {
        return this == NHAP || this == LOI;
    }
}
