package vn.shop.crm.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.web.NavMenu;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Hộp thư chung dùng tài khoản adh: chỉ cấp vé cho người đã đăng nhập, chỉ gửi vé tới địa chỉ hub đã khai báo. */
@TestPropertySource(properties = {"app.hub.login-secret=" + HubLoginTest.SECRET,
        "app.hub.urls=https://hub.khac.vn,https://hub.vidu.vn", "app.admin.username=chu", "app.admin.password=mat-khau-gia"})
class HubLoginTest extends AbstractPostgresTest {

    static final String SECRET = "khoa-gia-chi-de-thu-0123456789abcdef";
    private static final String CHALLENGE = "ab".repeat(32);
    private static final String ASK = "/dang-nhap-hop-thu?hub=https://hub.vidu.vn&ma=" + CHALLENGE;

    @Autowired
    WebApplicationContext context;
    @Autowired
    NavMenu menu;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private static void assertTicket(String url) {
        String prefix = "https://hub.vidu.vn/dang-nhap/ve?ve=";
        assertThat(url).startsWith(prefix);
        String[] parts = url.substring(prefix.length()).split("\\.");
        assertThat(Long.parseLong(parts[0]) - Instant.now().getEpochSecond()).isBetween(50L, 60L);
        assertThat(parts[1]).isEqualTo(HubLogin.sign(SECRET, "https://hub.vidu.vn", parts[0], CHALLENGE));
    }

    /** Cùng giá trị với test bên hub (AdhLoginTest): đổi cách ký ở một bên là test đỏ. */
    @Test
    void chuoiKyKhopVoiHub() {
        assertThat(HubLogin.sign(SECRET, "https://hub.vidu.vn", "1800000000", CHALLENGE)).isEqualTo("31ddf2763d54d81455d656817da2952f974c9e1628aa2076140d4d7b32395c62");
    }

    @Test
    void daDangNhapThiCapVeNgay() throws Exception {
        assertTicket(mvc.perform(get(ASK).with(user("chu").roles("OWNER"))).andExpect(status().isSeeOther())
                .andReturn().getResponse().getRedirectedUrl());
    }

    @Test
    void chuaDangNhapThiQuaTrangDangNhapRoiMoiCapVe() throws Exception {
        var session = (MockHttpSession) mvc.perform(get(ASK)).andExpect(redirectedUrl("/login")).andReturn().getRequest().getSession();
        mvc.perform(post("/login").session(session).with(csrf()).param("username", "chu").param("password", "sai"))
                .andExpect(redirectedUrl("/login?error"));
        String next = mvc.perform(post("/login").session(session).with(csrf()).param("username", "chu").param("password", "mat-khau-gia"))
                .andReturn().getResponse().getRedirectedUrl();
        assertThat(next).startsWith("/dang-nhap-hop-thu?");
        assertTicket(mvc.perform(get(next).session(session)).andReturn().getResponse().getRedirectedUrl());
    }

    @Test
    void dangNhapThuongVanVeTongQuan() throws Exception {
        var session = (MockHttpSession) mvc.perform(get("/customers")).andReturn().getRequest().getSession();
        mvc.perform(post("/login").session(session).with(csrf()).param("username", "chu").param("password", "mat-khau-gia"))
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void khongGuiVeToiDiaChiLaHayMaSaiKhuon() throws Exception {
        for (String q : new String[]{"hub=https://la.vn&ma=" + CHALLENGE, "hub=https://hub.vidu.vn.la.vn&ma=" + CHALLENGE,
                "hub=https://hub.vidu.vn&ma=x", "ma=" + CHALLENGE, "hub=https://hub.vidu.vn"}) {
            mvc.perform(get("/dang-nhap-hop-thu?" + q).with(user("chu").roles("OWNER"))).andExpect(status().isNotFound());
        }
        mvc.perform(get(ASK).with(user("nv").roles("STAFF"))).andExpect(status().isForbidden());
    }

    @Test
    void menuMoHubCungTenMien() throws Exception {
        assertThat(menu.groups("/").getFirst().items()).extracting(NavMenu.Item::label).contains("Hộp thư chung");
        mvc.perform(get("https://adh.vidu.vn/hop-thu-chung").with(user("chu").roles("OWNER")))
                .andExpect(redirectedUrl("https://hub.vidu.vn/hop-thu"));
        String csp = mvc.perform(get("/login")).andReturn().getResponse().getHeader("Content-Security-Policy");
        assertThat(csp).contains("form-action 'self' https://hub.khac.vn https://hub.vidu.vn;");
    }

    @Test
    void thieuKhoaThiTat() {
        for (String s : new String[]{"", "ngan"}) {
            var off = new HubLogin(s, "https://hub.vidu.vn", java.time.Clock.systemUTC());
            assertThat(off.enabled()).isFalse();
            assertThat(off.formTargets()).isEmpty();
            assertThat(off.ticket("https://hub.vidu.vn", CHALLENGE).getStatusCode().value()).isEqualTo(404);
        }
    }
}
