package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tự bật dùng chung khi có khách chờ: tắt mặc định, chỉ khi có khách chờ, chậm, không động vào nhóm người đã thu hồi. */
@Import(ZaloSharedGroupAutoTest.Config.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.shared-groups.enabled=true"
})
class ZaloSharedGroupAutoTest extends AbstractPostgresTest {
    private static final String OWNER_TAG = "100000000001";
    private static final String OTHER_TAG = "100000000002";
    private static final String LINK = "https://zalo.me/g/auto";

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        ZaloTestClock autoClock() {
            return new ZaloTestClock();
        }
    }

    @Autowired WebApplicationContext context;
    @Autowired GroupService groups;
    @Autowired ZaloSharedGroupAuto sharedAuto;
    @Autowired ZaloSharedGroupGrants grants;
    @Autowired ZaloAutoSettings autoSettings;
    @Autowired AppSettings settings;
    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired ZaloTestClock clock;
    @MockitoBean ZaloAccountRegistry accounts;
    @MockitoBean ZaloLink bridge;

    long group;
    long invitation;

    @BeforeEach
    void setup() {
        clock.set(LocalDateTime.of(2026, 12, 15, 10, 0));
        jdbc.sql("UPDATE zalo_account SET account_tag = :t WHERE id = 1").param("t", OWNER_TAG).update();
        jdbc.sql("INSERT INTO zalo_account (id, label, enabled, account_tag) VALUES (2, 'Phiên 2', true, :t)").param("t", OTHER_TAG).update();
        when(accounts.active()).thenReturn(List.of(1L, 2L));
        when(accounts.selectable(1)).thenReturn(true);
        when(accounts.selectable(2)).thenReturn(true);
        when(accounts.views()).thenReturn(List.of(new ZaloAccountRegistry.View(1, "Phiên 1", true), new ZaloAccountRegistry.View(2, "Phiên 2", true)));
        for (long account : List.of(1L, 2L)) {
            ZaloAccountContext.run(account, () -> autoSettings.setMode(ZaloMode.AUTO, true, "test"));
        }
        var csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T1,DH1,05/01/2026 09:00:00,Khách thử,0900000001,Hà Nội,Giao thành công\n";
        long batch = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(batch, null);
        imports.commit(batch, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        invites.createCampaign("Đợt thử", "Chào {ten}, {cua_hang} tư vấn.", 14, 20);
        // khách đã kết bạn với tài khoản 1 và đang chờ nhóm
        invitation = jdbc.sql("""
                UPDATE invitation i SET account_id = 1, status = 'FRIENDED', sent_at = now(), friended_at = now(), zalo_uid = '700001'
                FROM customer c WHERE c.id = i.customer_id AND c.phone = '+84900000001' RETURNING i.id""").query(Long.class).single();
        // nhóm Hà Nội của tài khoản 2 (khách chờ ở tài khoản 1 không có nhóm nào hợp)
        group = groups.create("Hà Nội - 01", LINK, 5, "P:ha-noi", 2);
        groups.setZaloGroupId(group, "700", 2);
        groups.setStatus(group, GroupStatus.OPEN);
        when(bridge.inspectGroup("700")).thenReturn(new ZaloSession.GroupInspection(true, true, false, true, LINK, OTHER_TAG, null));
        when(bridge.resolveGroupInviteLink(LINK, OWNER_TAG)).thenReturn("710");
        when(bridge.inspectGroup("710")).thenReturn(new ZaloSession.GroupInspection(true, false, false, false, null, OWNER_TAG, null));
        when(bridge.joinGroupViaLink("710", LINK, OWNER_TAG))
                .thenReturn(ZaloSession.JoinGroupResult.of(ZaloSession.JoinGroupOutcome.PENDING, "Z240"));
    }

    private void turnOn() {
        sharedAuto.setEnabled(true, "test");
    }

    @Test
    void offByDefaultTouchesNothing() {
        assertThat(sharedAuto.enabled()).isFalse();
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.OFF);
        verifyNoInteractions(bridge);
    }

    @Test
    void waitingCustomerWithNoLocalGroupSendsOneSlowJoinAndTheNextRoundWaits() {
        turnOn();
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.JOINED);
        verify(bridge, times(1)).joinGroupViaLink("710", LINK, OWNER_TAG);
        verify(bridge, never()).addToGroup(any(), any());
        assertThat(jdbc.sql("SELECT approved_by FROM zalo_shared_group_join WHERE group_id = :g AND account_id = 1")
                .param("g", group).query(String.class).single()).isEqualTo(ZaloSharedGroupAuto.ACTOR);
        assertThat(sharedAuto.status().joinsToday()).isEqualTo(1);
        // chưa đủ 30 phút: không làm thêm
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOT_DUE);
        clock.advance(Duration.ofMinutes(31));
        // lượt đang chờ Zalo, cặp đã có lượt chưa xong: không gửi lại
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOTHING);
        verify(bridge, times(1)).joinGroupViaLink("710", LINK, OWNER_TAG);
    }

    @Test
    void doesNothingWhenThereIsNoWaitingCustomerOrALocalGroupFits() {
        turnOn();
        jdbc.sql("UPDATE invitation SET status = 'SENT' WHERE id = :i").param("i", invitation).update();
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOTHING);
        jdbc.sql("UPDATE invitation SET status = 'FRIENDED' WHERE id = :i").param("i", invitation).update();
        long own = groups.create("Hà Nội - 02", "https://zalo.me/g/own", 5, "P:ha-noi", 1);
        groups.setStatus(own, GroupStatus.OPEN);
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOTHING);
        verify(bridge, never()).joinGroupViaLink(any(), any(), any());
    }

    @Test
    void outsideTheSendingWindowOrWhenPausedOrDuplicatedNothingHappens() {
        turnOn();
        clock.set(LocalDateTime.of(2026, 12, 15, 23, 0));
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOT_DUE);
        clock.set(LocalDateTime.of(2026, 12, 15, 10, 0));
        settings.pauseAll("thử", "test");
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOT_DUE);
        settings.resumeAll("test");
        groups.create("hà nội - 01", "https://zalo.me/g/other", 5, "P:ha-noi", 2); // trùng tên: nghi trùng
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOTHING);
        verify(bridge, never()).joinGroupViaLink(any(), any(), any());
    }

    @Test
    void neverTouchesAGroupWhoseSharingAPersonRevoked() {
        turnOn();
        jdbc.sql("""
                INSERT INTO zalo_group_add_grant (group_id, account_id, bridge_group_id, account_tag, owner_tag, state, approved_by, verified_at, changed_by)
                VALUES (:g, 1, '710', :a, :o, 'REVOKED', 'admin', now(), 'admin')""")
                .param("g", group).param("a", OWNER_TAG).param("o", OTHER_TAG).update();
        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.NOTHING);
        verify(bridge, never()).joinGroupViaLink(any(), any(), any());
    }

    @Test
    void expiringGrantIsReverifiedByReadingOnlyAndNeverRejoins() {
        turnOn();
        grants.setGroupEnabled(group, true);
        jdbc.sql("""
                INSERT INTO zalo_group_add_grant (group_id, account_id, bridge_group_id, account_tag, owner_tag, state, approved_by, verified_at, changed_by)
                VALUES (:g, 1, '710', :a, :o, 'APPROVED', 'admin', now() - interval '6 days', 'admin')""")
                .param("g", group).param("a", OWNER_TAG).param("o", OTHER_TAG).update();
        when(bridge.inspectGroup("710")).thenReturn(new ZaloSession.GroupInspection(true, true, false, true, LINK, OWNER_TAG, null));

        assertThat(sharedAuto.step()).isEqualTo(ZaloSharedGroupAuto.Step.REFRESHED);

        assertThat(jdbc.sql("SELECT verified_at > now() - interval '1 day' FROM zalo_group_add_grant WHERE group_id = :g AND account_id = 1")
                .param("g", group).query(Boolean.class).single()).isTrue();
        verify(bridge, never()).joinGroupViaLink(any(), any(), any());
        assertThat(sharedAuto.step()).isNotEqualTo(ZaloSharedGroupAuto.Step.REFRESHED); // đang nghỉ 6 giờ
    }

    @Test
    void onlyTheOwnerRoleCanSwitchItAndItNeedsTheSystemSwitch() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/zalo/shared-groups-auto").with(user("worker")).with(csrf()).param("on", "true"))
                .andExpect(status().isForbidden());
        assertThat(sharedAuto.enabled()).isFalse();
        mvc.perform(post("/zalo/shared-groups-auto").with(user("admin").roles("OWNER")).with(csrf()).param("on", "true"))
                .andExpect(redirectedUrl("/groups"));
        assertThat(sharedAuto.enabled()).isTrue();
        mvc.perform(post("/zalo/shared-groups-auto").with(user("admin").roles("OWNER")).with(csrf()).param("on", "false"))
                .andExpect(redirectedUrl("/groups"));
        assertThat(sharedAuto.enabled()).isFalse();
    }
}
