package vn.shop.crm.customers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.imports.TikTokImportService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 16/12/2026 (rà soát 15/12, việc 10, chủ dự án duyệt): đơn TikTok là bán trên sàn, không có số điện thoại; file đơn TikTok chỉ còn là danh mục
 * sản phẩm, KHÔNG tạo hay ghép khách (11/12 đến 16/12 có tạo khách theo ID TikTok). Khách bắt buộc có số điện thoại; "Khách từ" chỉ còn J&amp;T và
 * Viettel Post.
 */
class TikTokCustomersTest extends AbstractPostgresTest {

    private static final String SHIP_HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n";
    private static final String HEADER = "Order ID,Seller SKU,Product Name,Variation,Tracking ID,Buyer Username,Recipient,Phone #,"
            + "Province,District,Detail Address\n";

    @Autowired
    ImportService imports;
    @Autowired
    TikTokImportService tiktok;
    @Autowired
    CustomerService customers;
    @Autowired
    WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // Một khách Viettel Post đã giao thành công (mua 1 lần), mã vận đơn JT1, số 0900000001.
        String csv = SHIP_HEADER + "JT1,DH1,05/01/2026 09:00:00,Khách Jay,0900000001,1 Duong A Xa B Hà Nội,Giao thành công,adh\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    private TikTokImportService.Report importTikTok(String rows) {
        long id = tiktok.createBatch("don.csv", (HEADER + rows).getBytes(StandardCharsets.UTF_8));
        var mapping = new TikTokImportService.Mapping(tiktok.open(id, null).headerRow(), tiktok.open(id, null).suggested());
        return tiktok.commit(id, mapping);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    @Test
    void fileTikTokChiNhapSanPhamKhongTaoHayGhepKhach() {
        var report = importTikTok(
                // người mua bị che số: trước đây tạo khách chỉ có ID TikTok
                "1,AO,Áo điều hòa,L,TT1,@Mua_Hang_A,N*** V**,(+84)******12,Hà Nội,Đống Đa,*** ***\n"
                        // người mua có số thật: trước đây tạo khách theo số
                        + "2,PIN,Pin 20000,,TT2,nguoi_b,Bình,0911222333,Hà Nội,x,y\n"
                        // cùng mã vận đơn và cùng số với khách Viettel Post: trước đây gắn ID TikTok vào khách đó
                        + "3,AO,Áo điều hòa,XL,JT1,khach_jay,Jay,0900000001,Hà Nội,x,y\n");
        assertThat(report.validRows()).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM customer")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM customer WHERE tiktok_id IS NOT NULL OR tiktok_seen_at IS NOT NULL")).isZero();
        assertThat(jdbc.sql("SELECT name FROM customer").query(String.class).single()).isEqualTo("Khách Jay");
        // danh mục sản phẩm vẫn được nhập
        assertThat(count("SELECT count(*) FROM tiktok_product")).isEqualTo(2); // AO (một SKU, hai phân loại) và PIN
    }

    @Test
    void khachBatBuocCoSoDienThoai() {
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO customer (phone, tiktok_id, segment, successful_purchases) VALUES (NULL, 'chi_id', 'NO_SUCCESSFUL_PURCHASE', 0)")
                .update()).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void khachTuChiConJtVaViettelPost() throws Exception {
        var row = customers.search(CustomerQuery.parse(Map.of("source", "VTP")), 50).items();
        assertThat(row).singleElement().satisfies(r -> assertThat(r.sources()).containsExactly(CustomerQuery.Source.VTP));
        assertThat(customers.search(CustomerQuery.parse(Map.of("source", "JT")), 50).total()).isZero();
        // địa chỉ cũ còn lưu ?source=TIKTOK vẫn mở được, chỉ là không còn khách nào
        assertThat(customers.search(CustomerQuery.parse(Map.of("source", "TIKTOK")), 50).total()).isZero();
        mvc.perform(get("/customers").with(user("admin").roles("OWNER"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"VTP\"")))
                .andExpect(content().string(not(containsString("value=\"TIKTOK\""))))
                .andExpect(content().string(not(containsString("value=\"NO_PHONE\""))));
    }
    @Test
    void trangDanhSachMoiCuChuyenSangDanhSachKhach() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/contacts").with(owner)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/customers?segment=ONE_TIME&approval=ELIGIBLE"));
        // mọi thứ của trang cũ có ở danh sách khách: số khách theo tình trạng duyệt (hàng "Duyệt mời" trong khối lọc), nút duyệt hàng loạt
        mvc.perform(get("/customers").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Duyệt mời")))
                .andExpect(content().string(containsString("Chờ duyệt")))
                .andExpect(content().string(containsString("Tôi xác nhận")))
                .andExpect(content().string(containsString("Tạo chiến dịch mời")));
        mvc.perform(get("/").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/contacts\""))));
    }
}
