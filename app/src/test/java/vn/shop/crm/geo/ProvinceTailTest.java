package vn.shop.crm.geo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Phần đuôi địa chỉ gửi cho Jev: bỏ số nhà, đường, chữ số, số điện thoại; chỉ giữ vài cấp cuối. */
class ProvinceTailTest {

    @Test
    void boSoNhaDuongVaChuSo() {
        String tail = ProvinceTail.of("Số 12 ngõ 5 đường Lê Lợi, Xóm Mới, Xã Phú Lương, Huyện Đại Từ");
        assertThat(tail).isEqualTo("Xóm Mới, Xã Phú Lương, Huyện Đại Từ");
        assertThat(tail).doesNotContainPattern("\\d").doesNotContainIgnoringCase("đường").doesNotContainIgnoringCase("ngõ");
    }

    @Test
    void chiGiuBaCapCuoi() {
        assertThat(ProvinceTail.of("Thôn A, Xóm B, Xã C, Huyện D, Tỉnh E")).isEqualTo("Xã C, Huyện D, Tỉnh E");
    }

    @Test
    void khongCoDauPhayChiLayVaiTuCuoiVaBoChuSo() {
        String tail = ProvinceTail.of("nha so 5 xom moi xa phu luong huyen dai tu");
        assertThat(tail).doesNotContainPattern("\\d");
        assertThat(tail.split(" ").length).isLessThanOrEqualTo(ProvinceTail.MAX_WORDS_NO_COMMA);
        assertThat(tail).endsWith("huyen dai tu");
    }

    @Test
    void soDienThoaiVaTenNguoiKhongRoRi() {
        String tail = ProvinceTail.of("Nguyễn Văn A 0912345678, Xã Phú Lương, Huyện Đại Từ");
        assertThat(tail).doesNotContain("0912345678").doesNotContainPattern("\\d{4,}");
    }

    @Test
    void quaNganHoacTrongThiRong() {
        assertThat(ProvinceTail.of(null)).isEmpty();
        assertThat(ProvinceTail.of("   ")).isEmpty();
        assertThat(ProvinceTail.of("12/3")).isEmpty();
        assertThat(ProvinceTail.hash("12/3")).isEmpty();
    }

    @Test
    void maBamOnDinhVaDoiKhiDiaChiDoi() {
        String a = ProvinceTail.hash("Số 1, Xã Phú Lương, Huyện Đại Từ");
        assertThat(a).isNotEmpty().isEqualTo(ProvinceTail.hash("Số 99, xã phú lương, huyện đại từ"));
        assertThat(a).isNotEqualTo(ProvinceTail.hash("Số 1, Xã Khác, Huyện Khác"));
    }
}
