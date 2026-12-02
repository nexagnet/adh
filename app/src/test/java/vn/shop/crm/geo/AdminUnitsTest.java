package vn.shop.crm.geo;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AdminUnitsTest {

    private final AdminUnits units = AdminUnits.standard();

    @Test
    void coBaMuoiBonTinhVaHonBaNganXaPhuong() {
        assertThat(units.provinces()).hasSize(34);
        assertThat(units.wardCount()).isBetween(3300, 3400);
        assertThat(units.datasetVersion()).startsWith("v");
        assertThat(units.latestDecree()).isNotBlank();
    }

    @Test
    void moiXaPhuongThuocMotTinhCoThatVaCoLoaiRoRang() {
        Set<String> codes = new HashSet<>();
        int total = 0;
        for (AdminProvince p : units.provinces()) {
            assertThat(p.code()).matches("\\d{2}");
            assertThat(units.wardsOf(p.code())).isNotEmpty();
            for (AdminWard w : units.wardsOf(p.code())) {
                total++;
                assertThat(w.code()).matches("\\d{5}");
                assertThat(codes.add(w.code())).as("mã %s trùng", w.code()).isTrue();
                assertThat(w.provinceCode()).isEqualTo(p.code());
                assertThat(w.kind()).isNotNull();
                assertThat(w.name()).isNotBlank();
                assertThat(w.fullName()).startsWithIgnoringCase(w.kind().label()).endsWith(w.name());
            }
        }
        assertThat(total).isEqualTo(units.wardCount());
    }

    @Test
    void traCuuTheoMa() {
        assertThat(units.province("79")).get().extracting(AdminProvince::name).isEqualTo("Hồ Chí Minh");
        assertThat(units.ward("00004")).get().extracting(AdminWard::name).isEqualTo("Ba Đình");
        assertThat(units.ward("00004")).get().extracting(AdminWard::kind).isEqualTo(AdminWard.Kind.PHUONG);
        assertThat(units.province("99")).isEmpty();
        assertThat(units.province(null)).isEmpty();
        assertThat(units.ward("abc")).isEmpty();
        assertThat(units.wardsOf("99")).isEmpty();
    }

    @Test
    void moiTinhCuDeuCoTinhMoiThatVaMoiTinhMoiCoItNhatMotTinhCu() {
        assertThat(LegacyProvinces.size()).isEqualTo(63);
        assertThat(VnGeo.all()).hasSize(63);
        Set<String> targets = new HashSet<>();
        for (Province old : VnGeo.all()) {
            String code = LegacyProvinces.newCode(old.code()).orElseThrow(() -> new AssertionError("thiếu tỉnh cũ " + old.code()));
            assertThat(units.province(code)).as("tỉnh mới %s của %s", code, old.name()).isPresent();
            targets.add(code);
        }
        assertThat(targets).hasSize(34);
    }

    @Test
    void tinhCuKhongDoiTenThiTrungTenVoiTinhMoi() {
        Province hanoi = VnGeo.byCode("ha-noi").orElseThrow();
        Province binhDuong = VnGeo.byCode("binh-duong").orElseThrow();
        AdminProvince hcm = units.province("79").orElseThrow();
        assertThat(LegacyProvinces.changed(hanoi, units.province("01").orElseThrow())).isFalse();
        assertThat(LegacyProvinces.changed(binhDuong, hcm)).isTrue();
    }
}
