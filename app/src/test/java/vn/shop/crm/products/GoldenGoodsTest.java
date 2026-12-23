package vn.shop.crm.products;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ProductGroup;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Bộ tên hàng mẫu do người xếp: chấm điểm AI, so với từ khóa, và chặn AI kém từ khóa hoặc chưa chấm khi bộ mẫu đủ lớn. */
class GoldenGoodsTest extends AbstractPostgresTest {

    @Autowired
    ProductCatalog catalog;
    @Autowired
    WebApplicationContext context;

    private String version = "jev 1";

    /** AI giả: đúng hết trừ các tên trong {@code wrong}; {@code down} thì không trả lời. */
    private ProductClassifierBackend fake(Set<String> wrong, boolean down) {
        return new ProductClassifierBackend() {
            @Override
            public String name() {
                return "jev";
            }

            @Override
            public String version() {
                return version;
            }

            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public Optional<List<ProductAiClassifier.Suggestion>> classify(List<ProductAiClassifier.Item> items) {
                if (down) {
                    return Optional.empty();
                }
                List<ProductAiClassifier.Suggestion> out = new ArrayList<>();
                items.forEach(i -> out.add(new ProductAiClassifier.Suggestion(i.id(),
                        EnumSet.of(wrong.contains(i.name()) ? ProductGroup.HANG_KHAC : ProductGroup.PIN), 0.9, false)));
                return Optional.of(out);
            }
        };
    }

    private GoldenGoodsService golden(ProductClassifierBackend b) {
        return new GoldenGoodsService(jdbc, new ProductClassifiers(Map.of("jev", b, "llm", b), "jev"), catalog);
    }

    /** {@code n} tên "pin x" mà từ khóa xếp đúng. */
    private void fill(GoldenGoodsService g, int n) {
        for (int i = 0; i < n; i++) {
            g.save("pin " + (char) ('a' + i), List.of(ProductGroup.PIN), false, "admin");
        }
    }

    @Test
    void chamDiemVaChanKhiKemTuKhoa() {
        var backend = fake(Set.of("pin a"), false);
        var g = golden(backend);
        fill(g, GoldenGoodsService.MIN_FOR_GATE - 1);
        assertThatCode(() -> g.requireGoodEnough("jev")).doesNotThrowAnyException(); // bộ mẫu còn nhỏ: như trước
        g.save("cục nguồn", List.of(ProductGroup.PIN), false, "admin"); // từ khóa xếp sai tên này
        assertThatThrownBy(() -> g.requireGoodEnough("jev")).isInstanceOf(ImportException.class).hasMessageContaining("chưa được chấm");

        g.score(backend, g.examples(), "admin");
        var s = g.scores().getFirst();
        assertThat(s.total()).isEqualTo(20);
        assertThat(s.correct()).isEqualTo(19);
        assertThat(s.keywordCorrect()).isEqualTo(19);
        assertThat(s.wrong()).singleElement().asString().startsWith("pin a: đúng là Pin, AI xếp Hàng khác");
        assertThatCode(() -> g.requireGoodEnough("jev")).doesNotThrowAnyException(); // bằng từ khóa là đạt

        var worse = fake(Set.of("pin a", "pin b"), false);
        g.score(worse, g.examples(), "admin");
        assertThatThrownBy(() -> g.requireGoodEnough("jev")).isInstanceOf(ImportException.class).hasMessageContaining("kém từ khóa");
    }

    @Test
    void doiBoMauThongTinHangHayMoHinhThiPhaiChamLai() {
        var backend = fake(Set.of(), false);
        var g = golden(backend);
        fill(g, 20);
        g.score(backend, g.examples(), "admin");
        assertThat(g.scores().getFirst().current()).isTrue();

        catalog.save("Bộ mẫu gồm pin", "admin");
        assertThat(g.scores().getFirst().current()).isFalse();
        g.score(backend, g.examples(), "admin");
        assertThat(g.scores().getFirst().current()).isTrue();

        version = "jev 2";
        assertThatThrownBy(() -> g.requireGoodEnough("jev")).isInstanceOf(ImportException.class);
        version = "jev 1";
        g.save("pin a", List.of(ProductGroup.PHU_KIEN_KHAC), false, "admin");
        assertThatThrownBy(() -> g.requireGoodEnough("jev")).isInstanceOf(ImportException.class);
    }

    @Test
    void aiDungGiuaChungThiKhongGhiDiem() {
        var backend = fake(Set.of(), true);
        var g = golden(backend);
        fill(g, 3);
        g.score(backend, g.examples(), "admin");
        assertThat(g.scores()).isEmpty();
        assertThat(g.progress().running()).isFalse();
        assertThat(g.progress().note()).contains("chưa ghi điểm nào");
    }

    @Test
    void lanChayThatVaBatDungThatDeuBiChan() {
        var backend = fake(Set.of(), false);
        var g = golden(backend);
        fill(g, 20);
        var groups = new ProductGroupService(jdbc, new ProductClassifiers(Map.of("jev", backend, "llm", backend), "jev"), g);
        assertThatThrownBy(() -> groups.startGoodsRun("jev", "admin", false)).isInstanceOf(ImportException.class);
        assertThat(jdbc.sql("SELECT count(*) FROM goods_ai_run").query(Long.class).single()).isZero();
        long run = jdbc.sql("INSERT INTO goods_ai_run (provider, status, min_confidence, created_by, shadow) "
                + "VALUES ('jev', 'DONE', 0.85, 't', TRUE) RETURNING id").query(Long.class).single();
        assertThatThrownBy(() -> groups.activateGoodsRun(run)).isInstanceOf(ImportException.class);
        g.score(backend, g.examples(), "admin");
        assertThatCode(() -> groups.activateGoodsRun(run)).doesNotThrowAnyException();
    }

    @Test
    void khongNhanSoDienThoaiHayNhomTrong() {
        var g = golden(fake(Set.of(), false));
        assertThatThrownBy(() -> g.save("pin 0912000111", List.of(ProductGroup.PIN), false, "a")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> g.save("pin", List.of(), false, "a")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> g.save("pin", List.of(ProductGroup.CHUA_RO), false, "a")).isInstanceOf(ImportException.class);
        assertThat(g.examples()).isEmpty();
    }

    @Test
    void trangLuuXemVaBoTenMau() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = user("admin").roles("OWNER");
        mvc.perform(post("/product-groups/golden").with(owner).param("goods", "đổi pin").param("group", "PIN")).andExpect(status().isForbidden());
        mvc.perform(post("/product-groups/golden").with(owner).with(csrf()).param("goods", "đổi pin").param("group", "PIN")
                .param("exchange", "true")).andExpect(redirectedUrl("/product-groups#bo-mau"));
        jdbc.sql("INSERT INTO goods_golden_score (provider, fingerprint, total, correct, keyword_correct, wrong, created_by) "
                + "VALUES ('jev', 'cu', 4, 1, 3, ARRAY['ten sai'], 'admin')").update();
        mvc.perform(get("/product-groups").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Bộ tên hàng mẫu")))
                .andExpect(content().string(containsString("đổi pin")))
                .andExpect(content().string(containsString("Điểm cũ, cần chấm lại")))
                .andExpect(content().string(containsString("1/4 (25%)")))
                .andExpect(content().string(containsString("ten sai")));
        mvc.perform(post("/product-groups/golden/remove").with(owner).with(csrf()).param("goods", "đổi pin"))
                .andExpect(redirectedUrl("/product-groups#bo-mau"));
        assertThat(jdbc.sql("SELECT count(*) FROM goods_golden").query(Long.class).single()).isZero();
        mvc.perform(post("/product-groups/golden/score").with(owner).with(csrf())).andExpect(status().isBadRequest()); // AI tắt
    }
}
