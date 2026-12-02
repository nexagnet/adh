package vn.shop.crm.geo;

/**
 * Một xã/phường/đặc khu. {@code code} là mã chính thức 5 chữ số, {@code name} là tên không kèm "Phường/Xã/Đặc khu"
 * (ví dụ "Ba Đình"), {@code fullName} là tên đầy đủ ("Phường Ba Đình").
 */
public record AdminWard(String code, String name, String fullName, String provinceCode, Kind kind, String postalCode) {

    public enum Kind {
        PHUONG("Phường"), XA("Xã"), DAC_KHU("Đặc khu");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }
}
