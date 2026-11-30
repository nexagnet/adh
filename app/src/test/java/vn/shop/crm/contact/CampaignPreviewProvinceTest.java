package vn.shop.crm.contact;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CampaignPreviewProvinceTest {

    private static CampaignPreview.Result result(List<CampaignPreview.ProvinceCount> by) {
        return new CampaignPreview.Result(10, 5, 12, List.of(), List.of(), by, null);
    }

    @Test
    void jsonChiCoTinhDaBietVaCoKhach() {
        var r = result(List.of(new CampaignPreview.ProvinceCount("can-tho", "Cần Thơ", 7),
                new CampaignPreview.ProvinceCount("", "Chưa rõ tỉnh", 2),
                new CampaignPreview.ProvinceCount("an-giang", "An Giang", 0)));
        assertThat(r.provinceJson()).isEqualTo("{\"can-tho\":{\"n\":\"Cần Thơ\",\"c\":7}}");
        assertThat(r.unknownProvince()).isEqualTo(2);
    }

    @Test
    void jsonRongKhiKhongCoTinhVaBoKyTuLa() {
        assertThat(result(List.of()).provinceJson()).isEqualTo("{}");
        var r = result(List.of(new CampaignPreview.ProvinceCount("a\"b<script>", "Tên \"lạ\"", 1)));
        assertThat(r.provinceJson()).doesNotContain("<", "\\\"lạ");
        assertThat(CampaignPreview.Result.failed("lỗi").provinceJson()).isEqualTo("{}");
    }
}
