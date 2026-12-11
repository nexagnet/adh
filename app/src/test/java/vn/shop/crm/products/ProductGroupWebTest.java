package vn.shop.crm.products;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Màn nhập đơn TikTok và trang "Nhóm hàng": bắt buộc đăng nhập và CSRF, luồng tải lên, chọn cột, xem trước, xác nhận, gán nhóm. */
class ProductGroupWebTest extends AbstractPostgresTest {

    private static final String FILE = "Order ID,Seller SKU,Product Name,Variation,Tracking ID,Recipient,Phone #\n"
            + "1,AO-1,Áo điều hòa mẫu,L,861000000001,Nguoi Mua Bi Mat,0912000111\n"
            + "2,PIN-1,Pin mẫu,,861000000002,Nguoi Mua Hai,0912000222\n";

    @Autowired
    WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static MockMultipartFile upload() {
        return new MockMultipartFile("file", "don.csv", "text/csv", FILE.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void chuaDangNhapKhongVaoDuoc() throws Exception {
        mvc.perform(get("/product-groups")).andExpect(redirectedUrl("/login"));
        mvc.perform(get("/imports/tiktok")).andExpect(redirectedUrl("/login"));
    }

    @Test
    void taiLenKhongCoCsrfBiTuChoi() throws Exception {
        mvc.perform(multipart("/imports/tiktok").file(upload()).with(user("admin").roles("OWNER")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/product-groups/assign").param("key", "AO-1").param("group", "PIN")
                .with(user("admin").roles("OWNER"))).andExpect(status().isForbidden());
    }

    @Test
    void napThongTinHangChoAi() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(post("/product-groups/catalog").param("text", "x").with(owner)).andExpect(status().isForbidden());
        mvc.perform(post("/product-groups/catalog").param("text", "Bộ mẫu gồm pin và quạt, giá 380000đ.").with(owner).with(csrf()))
                .andExpect(redirectedUrl("/product-groups#thong-tin-hang"));
        mvc.perform(get("/product-groups").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Bộ mẫu gồm pin và quạt, giá 380000đ.")));
        // có số điện thoại thì không lưu: chữ cũ còn nguyên
        mvc.perform(post("/product-groups/catalog").param("text", "Gọi 0912000111").with(owner).with(csrf()));
        mvc.perform(get("/product-groups").with(owner))
                .andExpect(content().string(containsString("Bộ mẫu gồm pin và quạt")))
                .andExpect(content().string(not(containsString("0912000111"))));
    }

    @Test
    void luongNhapGanNhomVaXemTrang() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/imports/tiktok").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Cách xuất file đơn từ TikTok Seller Center")));

        MvcResult up = mvc.perform(multipart("/imports/tiktok").file(upload()).with(owner).with(csrf()))
                .andExpect(status().is3xxRedirection()).andReturn();
        String mapping = up.getResponse().getRedirectedUrl();
        assertThat(mapping).matches("/imports/tiktok/\\d+/mapping");

        String page = mvc.perform(get(mapping).with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tracking ID")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(page).doesNotContain("Nguoi Mua Bi Mat").doesNotContain("0912000111"); // không hiện dữ liệu người mua

        String base = mapping.substring(0, mapping.length() - "/mapping".length());
        var form = post(base + "/preview").with(owner).with(csrf()).param("headerRow", "1")
                .param("col_TRACKING_NO", "Tracking ID").param("col_PRODUCT_NAME", "Product Name")
                .param("col_SKU", "Seller SKU").param("col_VARIATION", "Variation");
        mvc.perform(form).andExpect(status().isOk())
                .andExpect(content().string(containsString("Xác nhận nhập")))
                .andExpect(content().string(not(containsString("Nguoi Mua"))));
        assertThat(jdbc.sql("SELECT count(*) FROM tiktok_product").query(Long.class).single()).isZero();

        MvcResult done = mvc.perform(post(base + "/commit").with(owner).with(csrf()).param("headerRow", "1")
                        .param("col_TRACKING_NO", "Tracking ID").param("col_PRODUCT_NAME", "Product Name")
                        .param("col_SKU", "Seller SKU").param("col_VARIATION", "Variation"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/product-groups")).andReturn();
        mvc.perform(get("/product-groups").with(owner).flashAttrs(done.getFlashMap()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Đã nhập xong file TikTok")))
                .andExpect(content().string(containsString("Áo điều hòa mẫu")))
                .andExpect(content().string(containsString("Pin mẫu")));

        // bấm xác nhận lần hai: báo lỗi rõ ràng
        mvc.perform(post(base + "/commit").with(owner).with(csrf()).param("headerRow", "1")
                        .param("col_TRACKING_NO", "Tracking ID").param("col_PRODUCT_NAME", "Product Name"))
                .andExpect(status().isBadRequest()).andExpect(content().string(containsString("đã được xác nhận")));

        mvc.perform(post("/product-groups/assign").with(owner).with(csrf()).param("key", "AO-1")
                        .param("group", "AO_DIEU_HOA").param("group", "PIN"))
                .andExpect(redirectedUrl("/product-groups"));
        assertThat(jdbc.sql("SELECT groups FROM tiktok_product WHERE product_key = 'AO-1'").query(String.class).single())
                .contains("AO_DIEU_HOA").contains("PIN");
        mvc.perform(get("/product-groups").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Áo điều hòa mẫu")))); // mặc định chỉ hiện sản phẩm chưa gán
        mvc.perform(get("/product-groups?show=tat-ca").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Áo điều hòa mẫu")));
        // không chọn nhóm nào: báo lỗi, không đổi gì
        mvc.perform(post("/product-groups/assign").with(owner).with(csrf()).param("key", "PIN-1"))
                .andExpect(status().isBadRequest());

        // nút "hỏi lại": cần CSRF, chỉ mở lại sản phẩm đã bị đánh dấu đã hỏi mà chưa có đề xuất
        jdbc.sql("UPDATE tiktok_product SET ai_at = now() WHERE product_key = 'PIN-1'").update();
        mvc.perform(post("/product-groups/reset-ai-misses").with(owner)).andExpect(status().isForbidden());
        mvc.perform(get("/product-groups?show=tat-ca").with(owner)).andExpect(status().isOk());
        mvc.perform(post("/product-groups/reset-ai-misses").with(owner).with(csrf()))
                .andExpect(redirectedUrl("/product-groups"));
        assertThat(jdbc.sql("SELECT count(*) FROM tiktok_product WHERE product_key = 'PIN-1' AND ai_at IS NOT NULL").query(Long.class).single())
                .isZero();
    }

    @Test
    void trangHienLanChayMotLanKetQuaChoDuyetVaHoanTac() throws Exception {
        var owner = user("admin").roles("OWNER");
        long run = jdbc.sql("INSERT INTO goods_ai_run (provider, status, total, processed, applied, skipped, min_confidence, created_by) "
                + "VALUES ('jev', 'DONE', 2, 2, 1, 1, 0.85, 'admin') RETURNING id").query(Long.class).single();
        jdbc.sql("INSERT INTO goods_ai_rule (goods, groups, confidence, applied, run_id) VALUES "
                + "('adh', ARRAY['AO_DIEU_HOA'], 0.95, TRUE, :r), ('chu la', ARRAY['PIN'], 0.6, FALSE, :r)").param("r", run).update();
        mvc.perform(get("/product-groups").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Chạy một lần")))
                .andExpect(content().string(containsString("Hoàn tác")))
                .andExpect(content().string(containsString("chu la")))
                .andExpect(content().string(containsString("Chờ bạn duyệt")));
        mvc.perform(post("/product-groups/goods-approve").with(owner).param("goods", "chu la")).andExpect(status().isForbidden());
        mvc.perform(post("/product-groups/goods-approve").with(owner).with(csrf()).param("goods", "chu la"))
                .andExpect(redirectedUrl("/product-groups#chay-mot-lan"));
        assertThat(jdbc.sql("SELECT applied FROM goods_ai_rule WHERE goods = 'chu la'").query(Boolean.class).single()).isTrue();
        mvc.perform(post("/product-groups/goods-run/" + run + "/undo").with(owner).with(csrf()))
                .andExpect(redirectedUrl("/product-groups#chay-mot-lan"));
        assertThat(jdbc.sql("SELECT count(*) FROM goods_ai_rule").query(Long.class).single()).isZero();
        // AI tắt: bắt đầu chạy báo lỗi rõ ràng
        mvc.perform(post("/product-groups/goods-run").with(owner).with(csrf())).andExpect(status().isBadRequest());
    }
}
