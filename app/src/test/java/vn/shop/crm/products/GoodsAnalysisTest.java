package vn.shop.crm.products;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.JevTestConfig;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phân tích chi tiết tên hàng theo mẫu chuẩn: đọc chữ, hỏi Jev (giả), gom cụm, đặt tên, ảnh mẫu. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0", "app.jev.daily-limit=100000"})
class GoodsAnalysisTest extends AbstractPostgresTest {

    private static final String CATALOG = """
            Chữ viết tắt: pk là phụ kiện.

            MẪU CHUẨN
            - M01 | Áo điều hòa lẻ | áo
            - M02 | Bộ phụ kiện pin 37V | pin, quạt, sạc, dây
            """;

    @Autowired
    GoodsAnalysisService analysis;
    @Autowired
    ProductCatalog catalog;
    @Autowired
    JevTestConfig.FakeDecisionClient jev;
    @Autowired
    WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.sql("TRUNCATE goods_detail, goods_cluster_name, catalog_model_image").update();
        jev.reset();
        catalog.save(CATALOG, "admin");
    }

    @Test
    void docChiTietTuChu() {
        GoodsFacts a = GoodsFacts.parse("2 x Áo rằn ri XXL không pin");
        assertThat(a.size()).isEqualTo("2XL");
        assertThat(a.color()).isEqualTo("rằn ri");
        assertThat(a.parts()).containsExactly("áo");
        assertThat(a.without()).containsExactly("pin");
        assertThat(a.exchange()).isFalse();
        GoodsFacts b = GoodsFacts.parse("1 x Đổi pin 37");
        assertThat(b.volt()).isEqualTo(37);
        assertThat(b.exchange()).isTrue();
        assertThat(b.cluster()).isEqualTo(GoodsFacts.parse("đổi pin 37v").cluster()).isEqualTo("đổi pin 37");
        // "đôi quạt" là một cặp quạt, không phải đổi hàng
        assertThat(GoodsFacts.parse("đôi quạt").exchange()).isFalse();
        assertThat(GoodsFacts.parse("1 áo lẻ").cluster()).isEqualTo(GoodsFacts.parse("2 áo lẻ").cluster());
        assertThat(GoodsFacts.models(CATALOG)).extracting(GoodsFacts.Model::code).containsExactly("M01", "M02");
    }

    @Test
    void phanTichGomCumVaDatTen() throws Exception {
        ship("1 x Đổi pin 37", "T1");
        ship("đổi pin 37v", "T2");
        ship("1 x Đổi pin 37", "T3");
        ship("gọi 0912000111", "T4"); // có số điện thoại: không phân tích, không gửi đi
        jev.handler = (state, qs) -> {
            Map<String, DecisionClient.Answer> out = new LinkedHashMap<>();
            qs.forEach((name, q) -> {
                String pick = name.equals("model") ? "M02" : "MUA_LE";
                out.put(name, new DecisionClient.ChoiceAnswer(pick, 0.7, Map.of(pick, 0.7)));
            });
            return out;
        };

        analysis.analyze();

        assertThat(jev.states).hasSize(2).noneMatch(s -> s.contains("0912000111"));
        var rows = analysis.clusters(10);
        assertThat(rows).hasSize(1);
        var row = rows.get(0);
        assertThat(row.orders()).isEqualTo(3);
        assertThat(row.model()).isEqualTo("Bộ phụ kiện pin 37V");
        assertThat(row.modelConf()).isEqualTo(70);
        assertThat(row.kind()).isEqualTo(GoodsAnalysisService.KINDS.get("DOI_HANG")); // chữ "đổi" thắng đoán của Jev
        assertThat(row.facts()).contains("pin 37V");

        analysis.nameCluster(row.cluster(), "Khách đổi pin", "admin");
        mvc.perform(get("/product-groups").with(user("admin").roles("OWNER"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách đổi pin")));
        analysis.clear();
        assertThat(analysis.clusters(10)).isEmpty();
    }

    @Test
    void anhMauTaiLenVaBaoLoiKhiKhongGuiDuocAnh() throws Exception {
        var owner = user("admin").roles("OWNER");
        byte[] jpg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0};
        mvc.perform(multipart("/product-groups/images").file(new MockMultipartFile("files", "M01.jpg", "image/jpeg", jpg))
                .with(owner)).andExpect(status().isForbidden());
        mvc.perform(multipart("/product-groups/images").file(new MockMultipartFile("files", "M01.jpg", "image/jpeg", jpg))
                .with(owner).with(csrf())).andExpect(redirectedUrl("/product-groups#anh-mau"));
        assertThat(analysis.models().get(0).hasImage()).isTrue();

        // Jev giả không hỗ trợ ảnh: phải thấy lỗi, không lặng lẽ bỏ qua
        analysis.checkImages(List.of("M01"));
        assertThat(analysis.models().get(0).error()).contains("chưa gửi được ảnh");
        assertThat(analysis.progress().note()).contains("M01");
        mvc.perform(get("/product-groups").with(owner)).andExpect(content().string(containsString("chưa gửi được ảnh")));
    }

    private void ship(String goods, String tracking) {
        long batch = jdbc.sql("""
                        INSERT INTO import_batch (carrier, filename, sha256, file_content) VALUES ('JT_EXPRESS', 'f.csv', :h, '\\x00')
                        RETURNING id""").param("h", tracking).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO shipment (carrier, tracking_no, receiver_phone_raw, receiver_phone, created_on, raw_status, status_key,
                                      canonical_status, goods, raw_payload, first_batch_id, last_batch_id)
                VALUES ('JT_EXPRESS', :t, 'x', '+84900000000', now(), 'x', 'x', 'DELIVERED', :g, '{}'::jsonb, :b, :b)""")
                .param("t", tracking).param("g", goods).param("b", batch).update();
    }
}
