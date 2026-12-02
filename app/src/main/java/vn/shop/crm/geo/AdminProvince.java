package vn.shop.crm.geo;

/** Một tỉnh/thành trong danh mục hành chính hai cấp (từ 01/07/2025). {@code code} là mã chính thức 2 chữ số. */
public record AdminProvince(String code, String name, String fullName) {
}
