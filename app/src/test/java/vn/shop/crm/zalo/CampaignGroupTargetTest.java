package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.zalo.ZaloInviteSender.Step;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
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

/**
 * Nhóm Zalo theo khách, không theo chiến dịch (30/11/2026): cờ riêng của chiến dịch "cho gom vào nhóm mới tự tạo" đã bỏ. Còn kiểm nấc khách quay lại
 * riêng của chiến dịch ở cùng tab Nhóm.
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000"})
class CampaignGroupTargetTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired GroupService groups;
    @Autowired InviteService invites;
    @Autowired ZaloAutoService zalo;
    @Autowired ZaloInviteSender sender;
    @Autowired ZaloMessageService messages;
    @Autowired ZaloAutoSettings cfg;
    @Autowired AppSettings appSettings;
    @Autowired FakeZaloGateway fake;
    @Autowired ZaloTestClock clock;
    @Autowired ZaloGroupCreationService creation;
    @Autowired WebApplicationContext context;

    long campaign;

    @BeforeEach
    void setUp() {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 1; i <= 5; i++) {
            csv.append("T").append(i).append(",DH").append(i).append(",05/01/2026 09:00:00,Khach ").append(i)
                    .append(",090000000").append(i).append(",1 Duong A Xa B Hà Nội,Giao thành công\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        long north = groups.create("Nhóm miền Bắc", "https://zalo.me/g/bac", 50, "R:BAC");
        groups.setStatus(north, GroupStatus.OPEN);
        groups.setZaloGroupId(north, "1001");
        contacts.approveAllCandidates();
        campaign = invites.createCampaign("Đợt 1", "Chào {ten}, {cua_hang} tư vấn.", 14, 20);
        clock.set(LocalDateTime.of(2026, 11, 22, 10, 0));
        fake.reset();
        appSettings.set("zalo.msg.enabled", "false", "test");
        appSettings.set("zalo.msg.daily", "10", "test");
        appSettings.set("zalo.msg.gap_seconds", "120", "test");
        appSettings.set("zalo.auto.mode", "OFF", "test");
        appSettings.set("campaigns.paused", "false", "test");
        cfg.reopen("test");
        cfg.setMode(ZaloMode.AUTO, true, "mẹ");
        messages.setEnabled(true, "mẹ");
        sender.approveCampaign(campaign, "mẹ");
    }

    private String col(String column, long invitationId) {
        return jdbc.sql("SELECT " + column + " FROM invitation WHERE id = :id").param("id", invitationId).query(String.class).optional().orElse(null);
    }

    /** Gửi Tin 1 cho khách đầu tiên rồi cho khách đó kết bạn. Trả mã lời mời và mã Zalo. */
    private long friend() {
        assertThat(sender.step()).isEqualTo(Step.INVITE_SENT);
        long inv = jdbc.sql("SELECT id FROM invitation WHERE status = 'SENT'").query(Long.class).single();
        String uid = col("zalo_target_uid", inv);
        fake.pushAdd(uid, null, 1);
        assertThat(zalo.poll()).isEqualTo(1);
        assertThat(col("status", inv)).isEqualTo("FRIENDED");
        return inv;
    }

    private void after(long seconds) {
        clock.advance(Duration.ofSeconds(seconds));
    }

    @Test
    void khachDongYKetBanDuocTuThemVaoNhomTheoKhachKhongTheoChienDich() {
        long inv = friend();
        assertThat(col("zalo_add_state", inv)).isEqualTo("QUEUED");
        assertThat(zalo.addNext()).isEqualTo(ZaloAutoService.Step.ADDED);
        assertThat(fake.adds).hasSize(1);
    }

    @Test
    void coCotCuChienDichTatTaoNhomCungKhongChanGomKhachVaoNhomMoi() {
        // 30/11/2026: tạo nhóm hoàn toàn theo khách đồng ý kết bạn; cột allow_group_creation cũ của chiến dịch không còn được xét
        jdbc.sql("UPDATE customer SET province = 'tphcm'").update();
        jdbc.sql("UPDATE invitation_campaign SET allow_group_creation = FALSE").update();
        long inv = friend();
        jdbc.sql("UPDATE invitation SET zalo_add_state = 'QUEUED'").update();
        assertThat(creation.waitingCustomers().stream().filter(w -> w.invitationId() == inv).count()).isEqualTo(1);
    }

    @Autowired vn.shop.crm.inbox.ComebackService comebacks;

    @Test
    void trangLuuNacKhachQuayLaiRiengCuaChienDichVaTuChoiNacLa() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/campaigns/" + campaign + "/comeback").with(csrf()).param("mode", "TASKS")).andExpect(status().is3xxRedirection());
        assertThat(comebacks.campaignMode(campaign)).isNull(); // chưa đăng nhập thì không lưu
        mvc.perform(post("/campaigns/" + campaign + "/comeback").with(user("admin")).with(csrf()).param("mode", "TASKS"))
                .andExpect(redirectedUrl("/campaigns/" + campaign));
        assertThat(comebacks.campaignMode(campaign)).isEqualTo(vn.shop.crm.inbox.ComebackService.Mode.TASKS);
        mvc.perform(get("/campaigns/" + campaign + "?tab=nhom").with(user("admin")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Khách từng từ chối nhưng nhắn lại muốn mua")));
        mvc.perform(post("/campaigns/" + campaign + "/comeback").with(user("admin")).with(csrf()).param("mode", "TUY_Y"))
                .andExpect(status().isBadRequest()).andExpect(content().string(containsString("không đúng")));
        mvc.perform(post("/campaigns/" + campaign + "/comeback").with(user("admin")).with(csrf()).param("mode", ""))
                .andExpect(redirectedUrl("/campaigns/" + campaign));
        assertThat(comebacks.campaignMode(campaign)).isNull();
    }
}
