package vn.shop.crm.assistant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.invite.InviteService;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** API chỉ đọc cho trợ lý Claude: chỉ token mới vào được, chỉ GET, chỉ số đếm, không lọt dữ liệu cá nhân nào. */
@TestPropertySource(properties = "app.assistant.enabled=true")
class AssistantApiTest extends AbstractPostgresTest {

    private static final String BASE = "/api/ro/v1";
    private static final List<String> ALL = List.of("/about", "/overview", "/health", "/imports");

    @Autowired WebApplicationContext context;
    @Autowired AssistantToken tokens;
    @Autowired AppSettings settings;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired RequestMappingHandlerMapping requestMappingHandlerMapping;
    MockMvc mvc;
    String token;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        token = tokens.create("chu");
    }

    private MockHttpServletResponse call(String path, String bearer) throws Exception {
        return mvc.perform(get(BASE + path).header("Authorization", "Bearer " + bearer)).andReturn().getResponse();
    }

    private void customers(int from, int count, String province) {
        for (int i = from; i < from + count; i++) {
            long id = jdbc.sql("""
                            INSERT INTO customer (phone, name, address, segment, successful_purchases, province, last_order_on)
                            VALUES (:p, 'Tran Thi BiMat', 'So 9 Duong KinDao', 'ONE_TIME', 1, :v, now()) RETURNING id""")
                    .param("p", String.format("+84913777%03d", i)).param("v", province).query(Long.class).single();
            contacts.approve(id);
        }
    }

    @Test
    void khongLotDuLieuCaNhan() throws Exception {
        customers(1, 12, "tphcm");
        invites.createCampaign("Chiến dịch Hè", "Chào {ten} TinMatRieng", 14, 12);
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_uid = 'ZaloIdBiMat' || id").update();
        jdbc.sql("INSERT INTO import_batch (carrier, filename, sha256, file_content) VALUES ('JT_EXPRESS', 'don-cua-BiMat.xlsx', 'shaBiMat', :c)")
                .param("c", "BiMat".getBytes(StandardCharsets.UTF_8)).update();
        jdbc.sql("INSERT INTO zalo_msg_log (scope, kind, outcome, code, account_id, at) VALUES ('REAL', 'INVITE', 'PERSON_ERROR', 'loi cua 0913777001', 1, now())").update();
        List<String> tokensOfCustomers = jdbc.sql("SELECT token FROM invitation").query(String.class).list();
        assertThat(tokensOfCustomers).hasSize(12);

        for (String path : ALL) {
            var r = call(path, token);
            String body = r.getContentAsString(StandardCharsets.UTF_8);
            assertThat(r.getStatus()).as(path).isEqualTo(200);
            assertThat(body).as(path).doesNotContain("BiMat", "KinDao", "913777", "TinMatRieng", token).doesNotContain(tokensOfCustomers);
        }
        assertThat(call("/overview", token).getContentAsString(StandardCharsets.UTF_8))
                .contains("\"tongKhach\":12", "\"invited\":12", "\"thuTu\":1,\"daGuiTin1\":12")
                .doesNotContain("Chiến dịch Hè");
        assertThat(call("/imports", token).getContentAsString(StandardCharsets.UTF_8)).contains("\"hang\":\"JT_EXPRESS\"");
    }

    @Test
    void nhomDuoiMuoiKhachBiAn() throws Exception {
        customers(1, 10, "tphcm");
        customers(20, 9, "hanoi");
        invites.createCampaign("Chiến dịch nhỏ", "Chào {ten}", 14, 9);
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now()").update();
        String body = call("/overview", token).getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("\"tongKhach\":19", "\"nhom\":\"Miền Nam\",\"soKhach\":10", "\"nhomBiAn\":1", "\"chienDichBiAn\":1")
                .doesNotContain("Miền Bắc", "Chiến dịch nhỏ");
    }

    @Test
    void chiTokenDungMoiVaoDuoc() throws Exception {
        assertThat(call("/overview", token).getStatus()).isEqualTo(200);
        assertThat(call("/overview", token + "x").getStatus()).isEqualTo(401);
        assertThat(call("/overview", "").getStatus()).isEqualTo(401);
        // Đăng nhập admin không mở được API, và token không mở được trang nào khác.
        mvc.perform(get(BASE + "/overview").with(user("chu").roles("OWNER"))).andExpect(status().isUnauthorized());
        mvc.perform(get("/customers").header("Authorization", "Bearer " + token)).andExpect(status().is3xxRedirection());

        String next = tokens.create("chu");
        assertThat(call("/about", token).getStatus()).isEqualTo(401);
        assertThat(call("/about", next).getStatus()).isEqualTo(200);
        tokens.revoke("chu");
        assertThat(call("/about", next).getStatus()).isEqualTo(401);
    }

    @Test
    void hetHanHoacTatThiKhongDungDuoc() {
        var later = new AssistantToken(settings, true, Clock.offset(Clock.systemUTC(), Duration.ofDays(AssistantToken.DAYS + 1)));
        assertThat(tokens.matches(token)).isTrue();
        assertThat(later.matches(token)).isFalse();
        assertThat(new AssistantToken(settings, false).matches(token)).isFalse();
    }

    @Test
    void chiLuuMaBam() {
        String saved = jdbc.sql("SELECT value FROM app_setting WHERE key LIKE '%assistant.token'").query(String.class).single();
        assertThat(saved).startsWith(AssistantToken.hash(token)).doesNotContain(token);
    }

    @Test
    void chiCoGet() throws Exception {
        mvc.perform(post(BASE + "/overview").with(csrf()).header("Authorization", "Bearer " + token)).andExpect(status().isMethodNotAllowed());
        var api = requestMappingHandlerMapping.getHandlerMethods().keySet().stream()
                .filter(i -> i.getPatternValues().stream().anyMatch(p -> p.startsWith("/api/ro"))).toList();
        // Thêm điểm cuối mới thì phải thêm vào ALL để test dữ liệu cá nhân quét tới.
        assertThat(api).flatExtracting(i -> i.getPatternValues()).containsExactlyInAnyOrderElementsOf(ALL.stream().map(p -> BASE + p).toList());
        assertThat(api).allSatisfy(i -> assertThat(i.getMethodsCondition().getMethods()).extracting(Enum::name).containsExactly("GET"));
    }

    @Test
    void goiQuaNhieuThiBiChan() {
        var filter = new AssistantApiFilter(tokens);
        for (int i = 0; i < AssistantApiFilter.PER_MINUTE; i++) {
            assertThat(filter.allow(5)).isTrue();
        }
        assertThat(filter.allow(5)).isFalse();
        assertThat(filter.allow(6)).isTrue();
    }

    @Test
    void trangTaoMaChiChoChuShopVaChiHienMotLan() throws Exception {
        mvc.perform(get("/assistant-token").with(user("nv").roles("STAFF"))).andExpect(status().isForbidden());
        String made = mvc.perform(post("/assistant-token/create").with(csrf()).with(user("chu").roles("OWNER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        var m = java.util.regex.Pattern.compile("adh_ro_[A-Za-z0-9_-]{43}").matcher(made);
        assertThat(m.find()).isTrue();
        assertThat(call("/about", m.group()).getStatus()).isEqualTo(200);
        String again = mvc.perform(get("/assistant-token").with(user("chu").roles("OWNER"))).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(again).contains("Đang có một mã").doesNotContain(m.group());
        mvc.perform(post("/assistant-token/revoke").with(csrf()).with(user("chu").roles("OWNER"))).andExpect(status().is3xxRedirection());
        assertThat(call("/about", m.group()).getStatus()).isEqualTo(401);
    }
}
