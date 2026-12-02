package vn.shop.crm.geo;

import org.junit.jupiter.api.Test;
import vn.shop.crm.geo.AddressMatch.Status;

import static org.assertj.core.api.Assertions.assertThat;

class AddressMatcherTest {

    private final AddressMatcher matcher = AddressMatcher.standard();

    private static String wardName(AddressMatch m) {
        return m.ward() == null ? null : m.ward().fullName();
    }

    @Test
    void coTuLoaiVaTenTinhThiKhopDuyNhat() {
        AddressMatch m = matcher.match("Phường Ba Đình, Hà Nội");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(m.autoFillable()).isTrue();
        assertThat(m.ward().code()).isEqualTo("00004");
        assertThat(m.province().code()).isEqualTo("01");
        assertThat(m.legacyName()).isFalse();
    }

    @Test
    void khongDauVaVietTat() {
        assertThat(wardName(matcher.match("so 5 pho Hang Bai, P. Ba Dinh, Ha Noi"))).isEqualTo("Phường Ba Đình");
        assertThat(wardName(matcher.match("so 5 p.Ba Dinh ha noi"))).isEqualTo("Phường Ba Đình");
        assertThat(wardName(matcher.match("Đặc khu Phú Quốc, An Giang"))).isEqualTo("Đặc khu Phú Quốc");
    }

    @Test
    void tenKhongCoTuLoaiVanKhopKhiDuyNhatVaDuDai() {
        AddressMatch m = matcher.match("Số 5 Hùng Vương, Ba Đình, Hà Nội");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(wardName(m)).isEqualTo("Phường Ba Đình");
    }

    @Test
    void tenDuongTrungTenPhuongKhongLamSaiKhiCoTuLoai() {
        // "Ngọc Hà" là tên đường ở đây, "phường Ba Đình" có từ loại nên thắng
        AddressMatch m = matcher.match("123 đường Ngọc Hà, Phường Ba Đình, Hà Nội");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(wardName(m)).isEqualTo("Phường Ba Đình");
    }

    @Test
    void haiTenKhongTuLoaiThiMoHoVaTraCaHai() {
        AddressMatch m = matcher.match("Ba Đình, Cầu Giấy, Hà Nội");
        assertThat(m.status()).isEqualTo(Status.WARD_AMBIGUOUS);
        assertThat(m.autoFillable()).isFalse();
        assertThat(m.ward()).isNull();
        assertThat(m.candidates()).extracting(AdminWard::fullName).containsExactlyInAnyOrder("Phường Ba Đình", "Phường Cầu Giấy");
    }

    @Test
    void tenTinhCuKhongTinhLaMotPhuongTrungTen() {
        // TP. Hồ Chí Minh có "Phường Bình Dương": chữ "Bình Dương" ở cuối địa chỉ là tỉnh cũ, không phải phường
        AddressMatch m = matcher.match("Bình Dương");
        assertThat(m.status()).isEqualTo(Status.PROVINCE_ONLY);
        assertThat(m.province().code()).isEqualTo("79");
        assertThat(m.legacyName()).isTrue();
    }

    @Test
    void tinhCuDuocDoiSangTinhMoiVaVanTimDuocPhuongMoi() {
        AddressMatch m = matcher.match("Phường Phú Lợi, Bình Dương");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(m.province().code()).isEqualTo("79");
        assertThat(m.ward().code()).isEqualTo("25750");
        assertThat(m.legacyName()).isTrue();
    }

    @Test
    void phuongTrungTenTinhDuocNhanKhiCoTuLoai() {
        AddressMatch m = matcher.match("Phường Bình Dương, Thành phố Hồ Chí Minh");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(m.ward().code()).isEqualTo("25760");
    }

    @Test
    void tenXaCuKhongConTrongDanhMucThiChiToiMucTinh() {
        AddressMatch m = matcher.match("Thôn 3, xã Không Có Tên Này, huyện Gì Đó, Nghệ An");
        assertThat(m.status()).isEqualTo(Status.PROVINCE_ONLY);
        assertThat(m.province().code()).isEqualTo("40");
        assertThat(m.ward()).isNull();
    }

    @Test
    void tenNganBatBuocCoTuLoaiDeKhoiNhamSoNhaVaTenRieng() {
        // "Kép" (3 chữ) là một phường của Bắc Ninh, nhưng không có "phường" đứng trước thì không nhận
        assertThat(matcher.match("xóm Kép, Bắc Ninh").status()).isEqualTo(Status.PROVINCE_ONLY);
        AddressMatch m = matcher.match("phường Kép, Bắc Ninh");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(wardName(m)).isEqualTo("Phường Kép");
    }

    @Test
    void tuLoaiSaiLoaiVanChapNhanKhiKhongCoDapAnTotHon() {
        // khách viết "xã Ba Đình" cho nơi nay là phường: vẫn là một đáp án duy nhất
        AddressMatch m = matcher.match("xã Ba Đình, Hà Nội");
        assertThat(m.status()).isEqualTo(Status.MATCHED);
        assertThat(wardName(m)).isEqualTo("Phường Ba Đình");
    }

    @Test
    void khongNhanRaTinhThiKhongDoan() {
        assertThat(matcher.match("phường Ba Đình").status()).isEqualTo(Status.PROVINCE_NOT_FOUND);
        assertThat(matcher.match("abc xyz").status()).isEqualTo(Status.PROVINCE_NOT_FOUND);
        assertThat(matcher.match("").status()).isEqualTo(Status.PROVINCE_NOT_FOUND);
        assertThat(matcher.match("   ").status()).isEqualTo(Status.PROVINCE_NOT_FOUND);
        assertThat(matcher.match(null).status()).isEqualTo(Status.PROVINCE_NOT_FOUND);
        assertThat(matcher.match("a".repeat(1001) + " Hà Nội").status()).isEqualTo(Status.PROVINCE_NOT_FOUND);
    }

    @Test
    void khongBaoGioChonXaNamNgoaiTinhDaNhan() {
        // "Ba Đình" chỉ có ở Hà Nội trong danh mục này; ghi tỉnh khác thì không được lấy phường của Hà Nội
        AddressMatch m = matcher.match("Phường Ba Đình, Nghệ An");
        assertThat(m.province().code()).isEqualTo("40");
        assertThat(m.status()).isEqualTo(Status.PROVINCE_ONLY);
    }
}
