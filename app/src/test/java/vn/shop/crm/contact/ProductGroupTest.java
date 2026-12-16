package vn.shop.crm.contact;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProductGroupTest {

    @Test
    void phanNhomGanDungTheoTuKhoa() {
        assertThat(ProductGroup.of("Áo điều hòa nam size L")).containsExactly(ProductGroup.AO_DIEU_HOA);
        assertThat(ProductGroup.of("AO DIEU HOA quạt đôi")).containsExactly(ProductGroup.AO_DIEU_HOA);
        assertThat(ProductGroup.of("Pin 20000mAh cho áo")).contains(ProductGroup.PIN);
        assertThat(ProductGroup.of("Pin sạc dự phòng 12V")).containsExactly(ProductGroup.PIN);
        assertThat(ProductGroup.of("Áo điều hòa kèm pin")).containsExactlyInAnyOrder(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN);
        assertThat(ProductGroup.of("Dây sạc type C")).containsExactly(ProductGroup.PHU_KIEN_KHAC);
        assertThat(ProductGroup.of("Pinterest sticker")).containsExactly(ProductGroup.PHU_KIEN_KHAC);
        assertThat(ProductGroup.of(null)).containsExactly(ProductGroup.CHUA_RO);
        assertThat(ProductGroup.of("   ")).containsExactly(ProductGroup.CHUA_RO);
        assertThat(ProductGroup.CHUA_RO.filterable()).isFalse();
        assertThat(ProductGroup.PIN.filterable()).isTrue();
    }

    /** Câu trả lời của chủ cửa hàng 16/12/2026 (rà soát 15/12, việc 7). */
    @Test
    void tuKhoaTheoCauTraLoiCuaChuCuaHang() {
        // bộ phụ kiện điều hòa có pin: là Pin, không phải Áo
        assertThat(ProductGroup.of("1 x Phụ kiện điều hòa")).containsExactly(ProductGroup.PIN);
        assertThat(ProductGroup.of("1 x Pk điều hoà")).containsExactly(ProductGroup.PIN);
        assertThat(ProductGroup.of("pk đh")).containsExactly(ProductGroup.PIN);
        // mah, 3.7v, pk 37 là pin
        assertThat(ProductGroup.of("1 cục 10000 mAh")).containsExactly(ProductGroup.PIN);
        assertThat(ProductGroup.of("2 cuc 37v")).containsExactly(ProductGroup.PIN);
        assertThat(ProductGroup.of("sạc 3.7V")).containsExactly(ProductGroup.PIN);
        assertThat(ProductGroup.of("pk 37")).containsExactly(ProductGroup.PIN);
        // dh, đh là áo; "điều hòa" đứng riêng không còn là áo
        assertThat(ProductGroup.of("1 x Dh")).containsExactly(ProductGroup.AO_DIEU_HOA);
        assertThat(ProductGroup.of("2 Đh xanh")).containsExactly(ProductGroup.AO_DIEU_HOA);
        assertThat(ProductGroup.of("quạt điều hòa mini")).containsExactly(ProductGroup.PHU_KIEN_KHAC);
        assertThat(ProductGroup.of("Áo điều hòa + pin 20000")).containsExactlyInAnyOrder(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN);
        // hàng khác
        assertThat(ProductGroup.of("Quần âu nam")).containsExactly(ProductGroup.HANG_KHAC);
        assertThat(ProductGroup.of("giày thể thao")).containsExactly(ProductGroup.HANG_KHAC);
        assertThat(ProductGroup.of("quần áo điều hòa")).containsExactly(ProductGroup.AO_DIEU_HOA);
        assertThat(ProductGroup.HANG_KHAC.filterable()).isTrue();
        // không nhầm
        assertThat(ProductGroup.of("dhl 123")).containsExactly(ProductGroup.PHU_KIEN_KHAC);
        assertThat(ProductGroup.of("37 cái móc")).containsExactly(ProductGroup.PHU_KIEN_KHAC);
    }
}