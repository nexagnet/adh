package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trang Nhóm Zalo chỉ đọc: gom theo vùng, hiện đủ tình trạng dùng chung, không gọi Zalo. */
@TestPropertySource(properties = "app.zalo.shared-groups.enabled=true")
class ZaloGroupOverviewTest extends AbstractPostgresTest {
    @Autowired WebApplicationContext context;
    @Autowired GroupService groups;
    @Autowired ZaloGroupOverview overview;
    @MockitoBean ZaloAccountRegistry accounts;
    @MockitoBean ZaloLink bridge;

    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        jdbc.sql("UPDATE zalo_account SET account_tag = '100000000001' WHERE id = 1").update();
        jdbc.sql("INSERT INTO zalo_account (id, label, enabled, account_tag) VALUES (2, 'Tài khoản thử 2', true, '100000000002')").update();
        when(accounts.views()).thenReturn(List.of(new ZaloAccountRegistry.View(1, "Phiên 1", true),
                new ZaloAccountRegistry.View(2, "Phiên 2", true)));
    }

    private long group(String name, String link, String scope, long account) {
        long id = groups.create(name, link, 5, scope, account);
        groups.setStatus(id, GroupStatus.OPEN);
        return id;
    }

    @Test
    void groupsAreBucketedByRegionAndEmptyRegionsAreHidden() {
        group("Tây Ninh - 01", "https://zalo.me/g/tn", "P:tay-ninh", 2);
        group("Hà Nội - 01", "https://zalo.me/g/hn", "S:DB_SONG_HONG", 1);
        group("Chung 01", "https://zalo.me/g/chung", null, 1);

        var sections = overview.build().sections();

        assertThat(sections).extracting(ZaloGroupOverview.Section::label)
                .containsExactly("Miền Bắc", "Miền Nam", "Nhóm chung (nhận khách mọi nơi)");
        assertThat(sections.get(1).cards()).singleElement().satisfies(c -> {
            assertThat(c.group().name()).isEqualTo("Tây Ninh - 01");
            assertThat(c.ownerLabel()).isEqualTo("Phiên 2");
            assertThat(c.sharing().level()).isEqualTo("muted");
            assertThat(c.sharing().headline()).isEqualTo("Chưa dùng chung");
        });
        assertThat(sections.get(1).spotsLeft()).isEqualTo(5);
    }

    @Test
    void sharingShowsStateOfEachGranteeAndFlagsDuplicatesAndExpiry() {
        long a = group("Tây Ninh - 01", "https://zalo.me/g/tn", "P:tay-ninh", 2);
        group("tây ninh - 01", "https://zalo.me/g/other", "P:tay-ninh", 2);
        jdbc.sql("UPDATE zalo_group SET shared_add_enabled = true, zalo_group_id = '555' WHERE id = :id").param("id", a).update();
        jdbc.sql("""
                INSERT INTO zalo_group_add_grant (group_id, account_id, bridge_group_id, account_tag, owner_tag, state, approved_by, verified_at, changed_by)
                VALUES (:g, 1, '777', '100000000001', '100000000002', 'APPROVED', 'admin', now() - interval '9 days', 'admin')
                """).param("g", a).update();
        jdbc.sql("""
                INSERT INTO zalo_shared_group_join (group_id, account_id, owner_group_id, actor_group_id, group_revision, owner_revision,
                  actor_revision, grant_revision, approved_by, activate, state)
                VALUES (:g, 1, '555', '777', 0, 0, 0, 0, 'admin', false, 'UNKNOWN')
                """).param("g", a).update();

        var tn = overview.build().sections().get(0).cards().stream()
                .filter(c -> c.group().id() == a).findFirst().orElseThrow();

        assertThat(tn.sharing().groupOn()).isTrue();
        assertThat(tn.sharing().level()).isEqualTo("warn");
        assertThat(tn.sharing().grantees()).singleElement().satisfies(g ->
                assertThat(g.text()).startsWith("Cần xác minh lại"));
        assertThat(tn.sharing().needsReconcile()).isTrue();
        assertThat(tn.duplicates()).containsExactly("tây ninh - 01");
        assertThat(tn.attention()).anyMatch(t -> t.startsWith("Nghi trùng")).anyMatch(t -> t.contains("đối chiếu"));
        assertThat(overview.build().sharingOn()).isEqualTo(1);
    }

    @Test
    void validGrantIsReportedUsableAndRegionWithoutRoomWarns() throws Exception {
        long a = group("Tây Ninh - 01", "https://zalo.me/g/tn", "P:tay-ninh", 2);
        jdbc.sql("UPDATE zalo_group SET shared_add_enabled = true, zalo_group_id = '555' WHERE id = :id").param("id", a).update();
        jdbc.sql("""
                INSERT INTO zalo_group_add_grant (group_id, account_id, bridge_group_id, account_tag, owner_tag, state, approved_by, verified_at, changed_by)
                VALUES (:g, 1, '777', '100000000001', '100000000002', 'APPROVED', 'admin', now() - interval '1 hour', 'admin')
                """).param("g", a).update();
        groups.recount(a, 5);

        var section = overview.build().sections().get(0);
        assertThat(section.cards().get(0).sharing().level()).isEqualTo("ok");
        assertThat(section.cards().get(0).sharing().headline()).isEqualTo("Đang dùng chung");
        assertThat(section.spotsLeft()).isZero();

        mvc.perform(get("/groups").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tổng quan theo vùng")))
                .andExpect(content().string(containsString("Dùng chung nhóm là gì?")))
                .andExpect(content().string(containsString("Đang dùng chung")))
                .andExpect(content().string(containsString("Quản lý dùng chung")));
        verifyNoInteractions(bridge);
    }
}
