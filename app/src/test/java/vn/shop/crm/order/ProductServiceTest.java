package vn.shop.crm.order;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class ProductServiceTest extends AbstractPostgresTest {

    @Autowired
    ProductService products;

    private long add(String name, String variant, String price, String group) {
        return products.create(name, variant, price, group, 400, "admin");
    }

    @Test
    void themVaDocGiaGoDauChamHoacPhay() {
        long id = add("  Áo   điều hòa ", " Size L ", "250.000", "225,000");
        ProductService.Product p = products.find(id).orElseThrow();
        assertThat(p.name()).isEqualTo("Áo điều hòa");
        assertThat(p.label()).isEqualTo("Áo điều hòa (Size L)");
        assertThat(p.price()).isEqualTo(250_000);
        assertThat(p.groupPrice()).isEqualTo(225_000);
        assertThat(p.priceFor(true)).isEqualTo(225_000);
        assertThat(p.priceFor(false)).isEqualTo(250_000);
        assertThat(p.priceText()).isEqualTo("250.000");
    }

    @Test
    void khongCoGiaNhomThiKhachTrongNhomTraGiaThuong() {
        ProductService.Product p = products.find(add("Pin", "", "100000", "")).orElseThrow();
        assertThat(p.groupPrice()).isNull();
        assertThat(p.priceFor(true)).isEqualTo(100_000);
        assertThat(p.label()).isEqualTo("Pin");
    }

    @Test
    void tuChoiGiaSaiVaDuLieuNgoaiMien() {
        assertThatThrownBy(() -> add("", "", "100000", null)).isInstanceOf(ImportException.class).hasMessageContaining("Tên hàng");
        assertThatThrownBy(() -> add("Áo", "", "", null)).isInstanceOf(ImportException.class).hasMessageContaining("giá bán");
        assertThatThrownBy(() -> add("Áo", "", "25.5", null)).isInstanceOf(ImportException.class).hasMessageContaining("số tiền");
        assertThatThrownBy(() -> add("Áo", "", "250k", null)).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> add("Áo", "", "500", null)).isInstanceOf(ImportException.class).hasMessageContaining("từ");
        assertThatThrownBy(() -> add("Áo", "", "40000000", null)).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> add("Áo", "", "200000", "250000")).hasMessageContaining("không được cao hơn");
        assertThatThrownBy(() -> products.create("Áo", "", "200000", null, null, "admin")).hasMessageContaining("Cân nặng");
        assertThatThrownBy(() -> products.create("Áo", "", "200000", null, 5, "admin")).hasMessageContaining("Cân nặng");
        assertThat(products.all()).isEmpty();
    }

    @Test
    void khongCoHaiMatHangDangBanCungTenVaLoai() {
        long id = add("Áo", "L", "200000", null);
        assertThatThrownBy(() -> add("ÁO", "l", "210000", null)).hasMessageContaining("cùng tên");
        add("Áo", "XL", "210000", null);
        products.setActive(id, false, "admin");
        long thayThe = add("Áo", "L", "220000", null);
        assertThatThrownBy(() -> products.setActive(id, true, "admin")).hasMessageContaining("Không bán lại được");
        assertThat(products.find(thayThe)).isPresent();
    }

    @Test
    void hetHangVaNgungBanKhongChonDuocNhungKhongBiXoa() {
        long a = add("A", "", "100000", null);
        long b = add("B", "", "100000", null);
        long c = add("C", "", "100000", null);
        products.setInStock(b, false, "admin");
        products.setActive(c, false, "admin");
        assertThat(products.sellable()).extracting(ProductService.Product::id).containsExactly(a);
        assertThat(products.all()).hasSize(3);
        assertThat(products.all().getLast().id()).isEqualTo(c);
    }

    @Test
    void suaMatHangKhongTonTaiThiBaoLoi() {
        assertThatThrownBy(() -> products.update(999, "A", "", "100000", null, 100, "admin")).hasMessageContaining("Không tìm thấy");
        assertThatThrownBy(() -> products.setInStock(999, false, "admin")).hasMessageContaining("Không tìm thấy");
        assertThatThrownBy(() -> products.setActive(999, false, "admin")).hasMessageContaining("Không tìm thấy");
    }

    @Test
    void moiThayDoiVaoSoVaHoanTacDuocTheoThuTuNguoc() {
        long id = add("Áo", "L", "200000", null);
        products.update(id, "Áo", "L", "250000", "230000", 400, "me");
        products.setInStock(id, false, "me");
        var changes = products.recentChanges(10);
        assertThat(changes).hasSize(3);
        assertThat(changes.get(0).lines()).containsExactly("Ghi hết hàng");
        assertThat(changes.get(1).lines()).contains("Giá bán 200.000 → 250.000 đ", "Giá nhóm không có → 230.000 đ");
        assertThat(changes.get(0).undoable()).isTrue();
        assertThat(changes.get(1).undoable()).isFalse();
        assertThat(changes.get(2).undoable()).isFalse(); // thêm mới không hoàn tác: dùng "Ngừng bán"

        long doiGia = changes.get(1).id();
        assertThatThrownBy(() -> products.undo(doiGia, "me")).hasMessageContaining("đã đổi tiếp");

        products.undo(changes.get(0).id(), "me");
        assertThat(products.find(id).orElseThrow().inStock()).isTrue();
        products.undo(doiGia, "me");
        ProductService.Product p = products.find(id).orElseThrow();
        assertThat(p.price()).isEqualTo(200_000);
        assertThat(p.groupPrice()).isNull();
        assertThatThrownBy(() -> products.undo(doiGia, "me")).hasMessageContaining("không hoàn tác được");
    }

    @Test
    void luuKhongDoiGiThiKhongGhiSo() {
        long id = add("Áo", "", "200000", null);
        products.update(id, "Áo", "", "200.000", "", 400, "me");
        products.setInStock(id, true, "me");
        assertThat(products.recentChanges(10)).hasSize(1);
    }
}
