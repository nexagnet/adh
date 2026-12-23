package vn.shop.crm.performance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.GroupOffer;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.inbox.ReplyInfo;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.zalo.ZaloAccountContext;
import vn.shop.crm.zalo.ZaloGroupSettings;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Mức ưu đãi đặt một chỗ: đổi một lần thì tin mời, tin chào nhóm, bảng thông tin trợ lý AI và trang Hiệu quả cùng đổi; câu ghi cứng số không bị đụng. */
class GroupOfferTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired GroupOffer offer;
    @Autowired InviteService invites;
    @Autowired ZaloGroupSettings groupSettings;
    @Autowired ReplyInfo info;
    @Autowired PerformanceService performance;
    @Autowired OfferUsage usage;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private void campaign(String name, String template, boolean archived) {
        jdbc.sql("INSERT INTO invitation_campaign (name, message_template, expires_days, created_by, archived_at) VALUES (:n, :t, 14, 'test', "
                + (archived ? "now()" : "NULL") + ")").param("n", name).param("t", template).update();
    }

    private String template(String name) {
        return jdbc.sql("SELECT message_template FROM invitation_campaign WHERE name = :n").param("n", name).query(String.class).single();
    }

    @Test
    void cauChuTheoTungMuc() {
        assertThat(GroupOffer.phrase(BigDecimal.TEN, true)).isEqualTo("giảm 10% so với TikTok, miễn ship");
        assertThat(GroupOffer.phrase(new BigDecimal("12.50"), false)).isEqualTo("giảm 12,5% so với TikTok");
        assertThat(GroupOffer.phrase(new BigDecimal("0.0"), true)).isEqualTo("miễn ship");
        assertThat(GroupOffer.phrase(BigDecimal.ZERO, false)).isEqualTo("ưu đãi riêng");
    }

    @Test
    void doiMotChoThiMoiNoiDoiTheo() {
        info.save(Map.of("offer", "Mua qua nhóm được {uu_dai}."), "mẹ");
        assertThat(info.block()).contains("giảm 10% so với TikTok, miễn ship").doesNotContain("{");

        offer.save(new BigDecimal("7"), false, "mẹ");

        String now = "được giảm 7% so với TikTok ạ";
        assertThat(invites.render(InviteService.DEFAULT_TEMPLATE, "Lan", "")).contains(now).doesNotContain("miễn ship").doesNotContain("{");
        assertThat(groupSettings.welcomeText()).contains(now).doesNotContain("miễn ship").doesNotContain("{");
        assertThat(info.block()).contains("giảm 7% so với TikTok.");
        assertThat(info.allowedText()).contains("7%").doesNotContain("{");
        assertThat(info.value("offer")).contains("{uu_dai}"); // ô soạn vẫn hiện đúng chữ chủ shop gõ
        assertThat(performance.settings().discountPercent()).isEqualByComparingTo("7");
        assertThat(performance.settings().freeShip()).isFalse();
    }

    @Test
    void dungChungChoMoiTaiKhoanZalo() {
        offer.save(new BigDecimal("8"), true, "mẹ");
        assertThat(ZaloAccountContext.settingKey(GroupOffer.KEY_DISCOUNT)).isEqualTo(GroupOffer.KEY_DISCOUNT);
        assertThat(jdbc.sql("SELECT value FROM app_setting WHERE key = 'performance.group_discount_percent'").query(String.class).single()).isEqualTo("8");
    }

    @Test
    void choDienVietKieuNaoCungDuocVaChoDienLaVanBiChan() {
        for (String slot : new String[]{"{uu_dai}", "{ưu đãi}", "{ Ưu_Đãi }", "{UU_DAI}"}) {
            assertThat(InviteService.checkTemplate("Được " + slot)).isEmpty();
            assertThat(invites.render("Được " + slot + " ạ", null, "")).isEqualTo("Được giảm 10% so với TikTok, miễn ship ạ");
        }
        groupSettings.setWelcome(true, "Được {ưu đãi} ạ", "", "mẹ");
        assertThat(groupSettings.welcomeText()).isEqualTo("Được giảm 10% so với TikTok, miễn ship ạ");
        assertThatThrownBy(() -> groupSettings.setWelcome(true, "Được {uu_dai_la} ạ", "", "mẹ")).isInstanceOf(ImportException.class);
        assertThat(InviteService.hasUnresolved(invites.render("Được {uu_dai_la} ạ", null, ""))).isTrue();
    }

    @Test
    void doiMucKhiConChienDichDungMucChungThiPhaiXacNhan() throws Exception {
        campaign("Đợt theo mức", "Mua trong nhóm được {uu_dai} ạ.", false);
        campaign("Đợt số cứng", "Mua trong nhóm giảm 10% ạ.", false);
        campaign("Đợt đã cất", "Mua trong nhóm được {uu_dai} ạ.", true);
        assertThat(usage.followingCampaigns()).containsExactly("Đợt theo mức");

        mvc.perform(post("/performance/settings").with(user("admin")).with(csrf()).param("discount", "5").param("freeShip", "true"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Đợt theo mức")))
                .andExpect(content().string(not(containsString("Đợt số cứng"))));
        assertThat(offer.discountPercent()).isEqualByComparingTo("10");

        // Không đổi câu chữ (10 và 10.0) thì sửa phí TikTok không bị hỏi.
        mvc.perform(post("/performance/settings").with(user("admin")).with(csrf()).param("discount", "10,0").param("freeShip", "true").param("fee", "9"))
                .andExpect(redirectedUrl("/performance"));

        mvc.perform(post("/performance/settings").with(user("admin")).with(csrf()).param("discount", "5").param("freeShip", "true")
                        .param("confirmCampaigns", "true"))
                .andExpect(redirectedUrl("/performance"));
        assertThat(invites.render(template("Đợt theo mức"), null, "")).contains("giảm 5% so với TikTok");
        // Câu ghi cứng số không bao giờ bị sửa hộ.
        assertThat(template("Đợt số cứng")).isEqualTo("Mua trong nhóm giảm 10% ạ.");
    }

    @Test
    void trangChiRoNoiGhiCungConSo() throws Exception {
        campaign("Đợt số cứng", "Mua trong nhóm giảm 10% ạ, miễn ship.", false);
        campaign("Đợt theo mức", "Được {uu_dai} ạ.", false);
        offer.save(new BigDecimal("5"), false, "mẹ");
        assertThat(usage.places()).anySatisfy(p -> {
            assertThat(p.name()).contains("Đợt số cứng");
            assertThat(p.status()).contains("Ghi cứng 10%", "đang khác mức chung", "vẫn nói miễn ship");
            assertThat(p.warn()).isTrue();
        }).anySatisfy(p -> {
            assertThat(p.name()).isEqualTo("Tin chào đầu nhóm");
            assertThat(p.follows()).isTrue();
            assertThat(p.warn()).isFalse();
        });
        mvc.perform(get("/performance").with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Mức ưu đãi dùng chung")))
                .andExpect(content().string(containsString("Ghi cứng 10%")))
                .andExpect(content().string(containsString("name=\"confirmCampaigns\"")));
        mvc.perform(get("/campaigns?tab=moi").with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("giảm 5% so với TikTok")));
        long id = jdbc.sql("SELECT id FROM invitation_campaign WHERE name = 'Đợt theo mức'").query(Long.class).single();
        mvc.perform(get("/campaigns/" + id + "?tab=tin").with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tin này đi theo mức ưu đãi dùng chung")));
    }
}
