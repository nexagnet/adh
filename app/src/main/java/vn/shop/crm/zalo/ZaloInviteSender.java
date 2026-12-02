package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.geo.VnGeo;
import vn.shop.crm.invite.CampaignSteps;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.safety.TestMode;
import vn.shop.crm.send.SendService;
import vn.shop.crm.zalo.ZaloMessageService.Delivery;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Tự gửi tin cho khách của CHIẾN DỊCH THẬT (D18, ADR-0002 mục 12), mỗi nhịp tối đa MỘT tin, qua {@link ZaloMessageService}
 * (công tắc, giờ, hạn mức, khoảng nghỉ cố định, cầu dao dùng chung).
 *
 * <ul>
 *   <li><b>Tin 1</b>: lời mời READY của chiến dịch ĐÃ ĐƯỢC DUYỆT tự gửi, mỗi khách đúng một lần (khóa bằng cập nhật có điều kiện
 *       READY→SENT trước khi gọi). Khách không còn đủ điều kiện liên hệ (đã từ chối, bị chặn, bị xóa) thì không bao giờ được gửi.
 *       Cầu nối tra mã Zalo lúc gửi; mã được lưu để khớp khi khách đồng ý kết bạn mà không cần số điện thoại.</li>
 * </ul>
 * Không biết kết quả (hết giờ chờ, Zalo không xác nhận, sập giữa chừng) thì lời mời ở lại FAILED để người kiểm tra tay,
 * không bao giờ tự gửi lại.
 */
@Service
public class ZaloInviteSender {

    private static final Logger log = LoggerFactory.getLogger(ZaloInviteSender.class);
    public static final String CHANNEL = "ZALO_AUTO";
    /** Mã của cầu nối: Zalo từ chối Tin 1 vì người nhận không nhận tin của người lạ (Z122). */
    static final String STRANGER_BLOCKED = "STRANGER_BLOCKED";
    /** Số lời mời xem xét mỗi nhịp để bỏ qua (và đóng) những khách không còn gửi được mà không làm tắc hàng. */
    private static final int SCAN = 25;

    public enum Step { NOT_ACTIVE, BLOCKED, NOTHING, INVITE_SENT, FOLLOWUP_SENT, FRIEND_SENT, FAILED_ONE, RETRY, TRIPPED, ASK_SENT, UNDO_DONE, ACCEPT_DONE }

    private record Invite(long id, long campaignId, long customerId, String phone, String name, String province, String token,
                          OffsetDateTime expiresAt, String template) {
    }

    private final JdbcClient jdbc;
    private final AppSettings settings;
    private final ZaloMessageService messages;
    private final ContactService contacts;
    private final InviteService invites;
    private final SendService sends;
    private final Clock clock;
    private final ZaloCampaignIntake intake;
    private final TestMode testMode;
    private final CampaignPolicy policy;
    private final CampaignSteps steps;
    private final ZaloFollowupSender followups;
    private final ZaloFriendRequestSender friendRequests;
    private final ZaloFriendAskSender friendAsks;
    private final ZaloFriendUndoSender friendUndos;
    private final ZaloFriendAcceptSender friendAccepts;
    private final CampaignAutoStop autoStop;
    private final RainHold rain;
    private final ZaloAccountBalancer balancer;

    public ZaloInviteSender(JdbcClient jdbc, AppSettings settings, ZaloMessageService messages, ContactService contacts,
                            InviteService invites, SendService sends, Clock clock,
                            ZaloCampaignIntake intake, TestMode testMode, CampaignPolicy policy, CampaignSteps steps,
                            ZaloFollowupSender followups, ZaloFriendRequestSender friendRequests, ZaloFriendAskSender friendAsks, ZaloFriendUndoSender friendUndos, ZaloFriendAcceptSender friendAccepts, CampaignAutoStop autoStop, RainHold rain,
                            ZaloAccountBalancer balancer) {
        this.balancer = balancer;
        this.friendUndos = friendUndos;
        this.friendAccepts = friendAccepts;
        this.friendAsks = friendAsks;
        this.autoStop = autoStop;
        this.rain = rain;
        this.steps = steps;
        this.followups = followups;
        this.friendRequests = friendRequests;
        this.intake = intake;
        this.policy = policy;
        this.testMode = testMode;
        this.jdbc = jdbc;
        this.settings = settings;
        this.messages = messages;
        this.contacts = contacts;
        this.invites = invites;
        this.sends = sends;
        this.clock = clock;
    }

    /** Một nhịp: gửi tối đa MỘT tin nếu được phép. */
    public Step step() {
        if (!messages.enabled() || settings.paused()) {
            return Step.NOT_ACTIVE;
        }
        // Chiến dịch có khách từ chối nhiều thì bị bỏ duyệt trước (không gọi Zalo); rồi mới tới chuyện nhận khách mới và gửi.
        autoStop.evaluate();
        // Chiến dịch đang tự nhận khách mới thì nhận khách mới đủ tiêu chí vào hàng chờ trước (không gọi Zalo).
        intake.intake();
        // Tin nhắc của chiến dịch nhiều lần gửi (D21 PR 5b): đi trước Tin 1 của khách mới vì có hạn, cùng hạn mức ngày và khoảng nghỉ.
        ZaloFollowupSender.Step follow;
        try {
            follow = followups.step();
        } catch (RuntimeException e) {
            // một lỗi ở phần tin nhắc không được làm kẹt Tin 1 của khách mới
            log.warn("Phần tin nhắc gặp lỗi: {}", e.getClass().getSimpleName());
            follow = ZaloFollowupSender.Step.NOTHING;
        }
        switch (follow) {
            case SENT -> {
                return Step.FOLLOWUP_SENT;
            }
            case FAILED_ONE -> {
                return Step.FAILED_ONE;
            }
            case RETRY -> {
                return Step.RETRY;
            }
            case TRIPPED -> {
                return Step.TRIPPED;
            }
            default -> {
                // không có tin nhắc nào đến hạn hoặc được phép: sang Tin 1
            }
        }
        // Khách đã nhận Tin 1 tự gửi lời mời kết bạn tới tài khoản phụ (25/11/2026): nhận ngay (khoảng nghỉ cố định ngắn như tin trả lời), đi trước mọi việc gửi đi khác.
        ZaloFriendAcceptSender.Step accept;
        try {
            accept = friendAccepts.step();
        } catch (RuntimeException e) {
            log.warn("Phần nhận lời mời kết bạn gặp lỗi: {}", e.getClass().getSimpleName());
            accept = ZaloFriendAcceptSender.Step.NOTHING;
        }
        switch (accept) {
            case DONE -> {
                return Step.ACCEPT_DONE;
            }
            case FAILED_ONE -> {
                return Step.FAILED_ONE;
            }
            case RETRY -> {
                return Step.RETRY;
            }
            case TRIPPED -> {
                return Step.TRIPPED;
            }
            default -> {
                // chưa có lời mời nào của khách đến lượt hoặc được phép: sang việc khác
            }
        }
        // Lời mời kết bạn cho người đã nhận Tin 1 (24/11/2026): đi trước Tin 1 của khách mới để khách vừa nhận Tin 1 thấy lời mời sớm; trần riêng mỗi ngày.
        ZaloFriendRequestSender.Step friend;
        try {
            friend = friendRequests.step();
        } catch (RuntimeException e) {
            log.warn("Phần lời mời kết bạn gặp lỗi: {}", e.getClass().getSimpleName());
            friend = ZaloFriendRequestSender.Step.NOTHING;
        }
        switch (friend) {
            case SENT -> {
                return Step.FRIEND_SENT;
            }
            case FAILED_ONE -> {
                return Step.FAILED_ONE;
            }
            case RETRY -> {
                return Step.RETRY;
            }
            case TRIPPED -> {
                return Step.TRIPPED;
            }
            default -> {
                // chưa có lời mời nào đến lượt hoặc được phép: sang Tin 1
            }
        }
        // Zalo báo danh sách lời mời đầy (Z223): lời mời kết bạn tạm dừng, nên khách đã nhận Tin 1 mà chưa được mời nhận thêm MỘT tin nhờ họ chủ động kết bạn lại.
        // Tin 1 của khách mới và thêm vào nhóm vẫn chạy (25/11/2026).
        ZaloFriendAskSender.Step ask;
        try {
            ask = friendAsks.step();
        } catch (RuntimeException e) {
            log.warn("Phần tin nhờ kết bạn lại gặp lỗi: {}", e.getClass().getSimpleName());
            ask = ZaloFriendAskSender.Step.NOTHING;
        }
        switch (ask) {
            case SENT -> {
                return Step.ASK_SENT;
            }
            case FAILED_ONE -> {
                return Step.FAILED_ONE;
            }
            case RETRY -> {
                return Step.RETRY;
            }
            case TRIPPED -> {
                return Step.TRIPPED;
            }
            default -> {
                // không có khách nào đến lượt hoặc được phép: sang Tin 1
            }
        }
        // Tin 1: hạn mức ngày tính theo số tin chủ động (Tin 1 và tin nhắc).
        var general = messages.blocker(ZaloMessageService.SCOPE_REAL, Kind.INVITE, null, null);
        if (general.isPresent() && general.get() != ZaloMessageService.Block.GAP) {
            return Step.BLOCKED;
        }
        // Gửi lại Tin 1 cho khách đã kết bạn sau khi Zalo từ chối Tin 1 vì họ không nhận tin người lạ (Z122): đi trước Tin 1 của khách mới.
        // Chưa đủ khoảng nghỉ chung vẫn xem tiếp: khách vừa đồng ý kết bạn được gửi lại Tin 1 sau 7 giây (cùng một khách), từng khách kiểm lại theo mã lời mời.
        Step again = resendBlocked();
        if (again != Step.NOTHING) {
            return again;
        }
        // Tin 1 "không rõ đã gửi chưa" mà người đã bấm xếp gửi lại (mỗi khách một lần, không bao giờ tự động).
        Step retried = retryUnknownInvite();
        if (retried != Step.NOTHING) {
            return retried;
        }
        Step invite = general.isPresent() ? Step.BLOCKED : sendNextInvite();
        if (invite != Step.NOTHING && invite != Step.BLOCKED) {
            return invite;
        }
        // Việc dọn dẹp, đi sau cùng: thu hồi lời mời kết bạn quá N ngày chưa ai đồng ý để danh sách lời mời đang chờ luôn còn chỗ (25/11/2026).
        ZaloFriendUndoSender.Step undo;
        try {
            undo = friendUndos.step();
        } catch (RuntimeException e) {
            log.warn("Phần thu hồi lời mời kết bạn gặp lỗi: {}", e.getClass().getSimpleName());
            undo = ZaloFriendUndoSender.Step.NOTHING;
        }
        return switch (undo) {
            case DONE -> Step.UNDO_DONE;
            case FAILED_ONE -> Step.FAILED_ONE;
            case RETRY -> Step.RETRY;
            case TRIPPED -> Step.TRIPPED;
            default -> invite;
        };
    }

    // ---------- Tin 1 ----------

    private Step sendNextInvite() {
        // D23: khách mới thuộc về tài khoản còn nhiều chỗ trống nhất; không phải lượt của tài khoản này thì để nhịp của tài khoản kia.
        var allocation = balancer.newCustomerAllocation();
        if (!allocation.testNumbers() && !allocation.ordinaryNumbers()) {
            return Step.NOTHING;
        }
        // Lịch và nhịp riêng của chiến dịch (D21 PR 4) chỉ để BỎ QUA chiến dịch chưa tới lượt, không bao giờ để gửi thêm; chiến dịch
        // chưa đặt gì thì không bị kiểm gì. Bỏ qua từ đầu để một chiến dịch đang chờ không làm tắc hàng của chiến dịch khác.
        List<Long> open = jdbc.sql("""
                        SELECT DISTINCT i.campaign_id FROM invitation i JOIN invitation_campaign k ON k.id = i.campaign_id
                        WHERE i.status = 'READY' AND k.auto_send_approved_at IS NOT NULL ORDER BY i.campaign_id""")
                .query(Long.class).list().stream().filter(id -> policy.blocker(id).isEmpty()).toList();
        if (open.isEmpty()) {
            return Step.NOTHING;
        }
        // Chiến dịch bật "hoãn khi mưa lớn": khách ở tỉnh đang mưa lớn bị bỏ qua nhịp này (chỉ hoãn); lọc ngay trong truy vấn để
        // những khách bị hoãn không chiếm hết SCAN và làm tắc khách ở tỉnh khác.
        String[] rainy = rain.rainyProvinces().toArray(new String[0]);
        List<Invite> candidates = jdbc.sql("""
                        SELECT i.id, i.campaign_id, i.customer_id, c.phone, c.name, c.province, i.token, i.expires_at, k.message_template
                        FROM invitation i JOIN customer c ON c.id = i.customer_id
                        JOIN invitation_campaign k ON k.id = i.campaign_id
                        WHERE i.status = 'READY' AND k.auto_send_approved_at IS NOT NULL AND i.campaign_id IN (:open)
                          AND (k.hold_on_rain = false OR c.province IS NULL OR NOT (c.province = ANY(:rainy)))
                          AND (CASE WHEN EXISTS (SELECT 1 FROM zalo_test_number t WHERE t.phone = c.phone)
                                    THEN :test_numbers ELSE :ordinary_numbers END)
                        """ + ZaloInboundGate.clearSql("i.customer_id") + " ORDER BY i.campaign_id, i.id LIMIT :n")
                .param("open", open).param("rainy", rainy).param("n", SCAN)
                .param("test_numbers", allocation.testNumbers()).param("ordinary_numbers", allocation.ordinaryNumbers())
                .query((rs, n) -> new Invite(rs.getLong("id"), rs.getLong("campaign_id"), rs.getLong("customer_id"),
                        rs.getString("phone"), rs.getString("name"), rs.getString("province"), rs.getString("token"),
                        rs.getObject("expires_at", OffsetDateTime.class), rs.getString("message_template"))).list();
        for (Invite c : candidates) {
            if (c.expiresAt().isBefore(OffsetDateTime.now(clock))) {
                closeUnsendable(c, "Link đã hết hạn");
                continue;
            }
            if (!contacts.stillEligible(c.customerId())) {
                closeUnsendable(c, "Không còn đủ điều kiện liên hệ");
                continue;
            }
            if (InviteService.hasUnresolved(invites.render(c.template(), c.name(), invites.linkFor(c.token()),
                    VnGeo.byCode(c.province()).orElse(null)))) {
                // Mẫu tin còn dấu {...} chưa thay được: không gửi, không đổi trạng thái; người sửa mẫu ở trang chiến dịch.
                log.warn("Chiến dịch {} có mẫu Tin 1 còn chỗ điền chưa thay được; bỏ qua, không gửi", c.campaignId());
                continue;
            }
            return sendInvite(c);
        }
        return Step.NOTHING;
    }

    /** Khách không còn gửi được: đóng lời mời (FAILED, có lý do) để không bị xem lại mỗi nhịp. Không gọi Zalo, không tính hạn mức. */
    private void closeUnsendable(Invite c, String reason) {
        int n = jdbc.sql("UPDATE invitation SET status = 'FAILED', last_error = :e WHERE id = :id AND status = 'READY'")
                .param("e", reason).param("id", c.id()).update();
        if (n > 0) {
            sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SKIPPED", reason, c.template());
        }
    }

    /** Nội dung Tin 1 của một lời mời (dùng cho cả lần gửi đầu và lần gửi lại). */
    private String inviteText(Invite c) {
        String text = invites.render(c.template(), c.name(), invites.linkFor(c.token()), VnGeo.byCode(c.province()).orElse(null));
        // Chiến dịch nhiều lần gửi: MÃ tự thêm câu xin ngừng vào cuối mọi lần gửi, kể cả Tin 1 (không phụ thuộc người soạn có nhớ hay không).
        if (steps.plan(c.campaignId()).multiple() && !text.contains(CampaignSteps.STOP_FOOTER)) {
            text = text + "\n" + CampaignSteps.STOP_FOOTER;
        }
        return text;
    }

    private Step sendInvite(Invite c) {
        String text = inviteText(c);
        long account = ZaloAccountContext.current();
        // Khóa lời mời và kiểm lại duyệt vì chủ shop có thể bỏ duyệt sau khi đã chọn khách.
        int claimed = jdbc.sql("""
                        UPDATE invitation SET status = 'SENT', sent_at = :at, sent_channel = :ch, account_id = :acct
                        WHERE id = :id AND status = 'READY'
                          AND EXISTS (SELECT 1 FROM invitation_campaign k
                                      WHERE k.id = invitation.campaign_id AND k.auto_send_approved_at IS NOT NULL)""")
                .param("at", OffsetDateTime.now(clock)).param("ch", CHANNEL).param("id", c.id())
                .param("acct", account).update();
        if (claimed == 0) {
            log.info("Tin 1 event=claim_skipped account={} campaign={} invitation={}", account, c.campaignId(), c.id());
            return Step.NOTHING;
        }
        log.info("Tin 1 event=claimed account={} campaign={} invitation={}", account, c.campaignId(), c.id());
        String digits = c.phone().replaceAll("\\D", "");
        Delivery d;
        try {
            d = messages.sendByPhone(ZaloMessageService.SCOPE_REAL, Kind.INVITE, c.id(), digits, text, null, null);
        } catch (RuntimeException e) {
            log.warn("Tin 1 event=send_exception account={} campaign={} invitation={} error={}",
                    account, c.campaignId(), c.id(), e.getClass().getSimpleName());
            failUnknown(c, "LOI_HE_THONG");
            return Step.TRIPPED;
        }
        log.info("Tin 1 event=delivery account={} campaign={} invitation={} status={} block={} bridge_result={} not_sent={}",
                account, c.campaignId(), c.id(), d.status(), d.block(),
                d.sent() == null ? null : d.sent().result(), d.certainlyNotSent());
        switch (d.status()) {
            case SENT -> {
                if (d.uid() != null) {
                    jdbc.sql("UPDATE invitation SET zalo_target_uid = :u WHERE id = :id").param("u", d.uid())
                            .param("id", c.id()).update();
                }
                recordTouch(c.id(), "SENT");
                sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SENT", "Tin 1 tự gửi qua bộ nối Zalo", c.template());
                contacts.event(c.customerId(), c.phone(), "INVITATION_SENT", "Kênh: " + vn.shop.crm.common.Labels.channelLabel(CHANNEL));
                return Step.INVITE_SENT;
            }
            case PERSON_ERROR -> {
                return personError(c, d);
            }
            case RETRY, BLOCKED -> {
                revert(c);
                return Step.RETRY;
            }
            default -> {
                if (d.certainlyNotSent()) {
                    revert(c); // cầu dao nhảy nhưng chắc chắn chưa gửi: mở lại thì gửi tiếp
                } else {
                    failUnknown(c, d.code());
                }
                return Step.TRIPPED;
            }
        }
    }

    private Step personError(Invite c, Delivery d) {
        String code = d.code() == null ? "LOI_NGUOI" : d.code();
        if ("DUPLICATE".equals(code)) {
            // cầu nối nhớ đã gửi Tin 1 cho mã Zalo này rồi: giữ SENT, không gửi lại
            if (d.uid() != null) {
                jdbc.sql("UPDATE invitation SET zalo_target_uid = :u WHERE id = :id").param("u", d.uid()).param("id", c.id()).update();
            }
            sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SKIPPED",
                    "Cầu nối báo đã gửi Tin 1 cho người này trước đó", c.template());
            return Step.FAILED_ONE;
        }
        if (STRANGER_BLOCKED.equals(code) && d.uid() != null) {
            return strangerBlocked(c, d.uid());
        }
        String reason = "NOT_FOUND".equals(code)
                ? "Không tìm thấy trên Zalo (số chưa có Zalo hoặc người này không cho tìm bằng số điện thoại)"
                : "Zalo từ chối gửi cho người này (mã " + code + ")";
        jdbc.sql("UPDATE invitation SET status = 'FAILED', last_error = :e WHERE id = :id").param("e", reason).param("id", c.id()).update();
        // "không tìm thấy" là chuyện thường của khách: ghi SKIPPED để không bị tính vào tự dừng vì lỗi gửi liên tiếp
        boolean common = "NOT_FOUND".equals(code) || code.startsWith("BAD_");
        sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, common ? "SKIPPED" : "FAILED", reason, c.template());
        if (!common) {
            sends.evaluateAutoStop();
        }
        return Step.FAILED_ONE;
    }

    private void revert(Invite c) {
        jdbc.sql("""
                        UPDATE invitation SET status = 'READY', sent_at = NULL, sent_channel = NULL, account_id = DEFAULT
                        WHERE id = :id AND status = 'SENT' AND sent_channel = :ch AND account_id = :acct""")
                .param("id", c.id()).param("ch", CHANNEL).param("acct", ZaloAccountContext.current()).update();
    }

    /**
     * Zalo từ chối Tin 1 vì người nhận không nhận tin nhắn của người lạ (Z122): lỗi RIÊNG người này, không dừng gì. Lời mời ở lại SENT cùng
     * mã Zalo của họ để {@link ZaloFriendRequestSender} gửi lời mời kết bạn; Tin 1 chưa tới nên sổ bước 1 ghi FAILED (không kích hoạt tin nhắc).
     * Khách đồng ý kết bạn thì {@link #resendBlocked} gửi lại Tin 1.
     */
    private Step strangerBlocked(Invite c, String uid) {
        jdbc.sql("UPDATE invitation SET zalo_target_uid = :u, tin1_blocked_at = :at WHERE id = :id")
                .param("u", uid).param("at", OffsetDateTime.now(clock)).param("id", c.id()).update();
        recordTouch(c.id(), "FAILED");
        sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SKIPPED",
                "Zalo không cho gửi Tin 1 vì khách không nhận tin người lạ (Z122); đã chuyển sang kết bạn trước, khách đồng ý thì gửi lại Tin 1", c.template());
        return Step.FAILED_ONE;
    }

    private record Resend(Invite invite, String uid) {
    }

    /**
     * Gửi lại Tin 1 cho khách đã đồng ý kết bạn sau khi Zalo từ chối Tin 1 (Z122), mỗi khách đúng một lần, cùng hạn mức, khoảng nghỉ và cầu dao
     * như mọi tin. Chỉ khi khách chưa nhắn lại, chưa vào nhóm, chưa hết hạn, chiến dịch còn được duyệt và khách còn đủ điều kiện liên hệ.
     * Giành chỗ (tin1_resent_at) TRƯỚC khi gọi: không rõ kết quả thì giữ nguyên, KHÔNG tự gửi lại. Gửi lỗi riêng người thì bỏ cuộc (khách vẫn
     * được thêm vào nhóm như khách thường).
     */
    private Step resendBlocked() {
        List<Resend> due = jdbc.sql("""
                        SELECT i.id, i.campaign_id, i.customer_id, c.phone, c.name, c.province, i.token, i.expires_at, k.message_template, i.zalo_target_uid
                        FROM invitation i JOIN customer c ON c.id = i.customer_id
                        JOIN invitation_campaign k ON k.id = i.campaign_id
                        WHERE i.tin1_blocked_at IS NOT NULL AND i.tin1_resent_at IS NULL AND i.friended_at IS NOT NULL
                          AND i.status IN ('SENT', 'CLICKED', 'FRIENDED') AND i.zalo_target_uid IS NOT NULL
                          AND i.inbound_at IS NULL AND i.joined_at IS NULL AND i.expires_at > :now AND (k.auto_send_approved_at IS NOT NULL OR (k.archived_at IS NOT NULL AND k.auto_stopped_at IS NULL))
                        """ + testMode.onlyTestSql("c.phone") + " AND " + ZaloAccountContext.sql("i.account_id") + ZaloInboundGate.clearSql("i.customer_id") + " ORDER BY i.friended_at, i.id LIMIT :n")
                .param("now", OffsetDateTime.now(clock)).param("n", SCAN)
                .query((rs, n) -> new Resend(new Invite(rs.getLong("id"), rs.getLong("campaign_id"), rs.getLong("customer_id"),
                        rs.getString("phone"), rs.getString("name"), rs.getString("province"), rs.getString("token"),
                        rs.getObject("expires_at", OffsetDateTime.class), rs.getString("message_template")), rs.getString("zalo_target_uid")))
                .list();
        for (Resend r : due) {
            Invite c = r.invite();
            if (policy.blocker(c.campaignId()).isPresent()) {
                continue;
            }
            if (!contacts.stillEligible(c.customerId())
                    || InviteService.hasUnresolved(invites.render(c.template(), c.name(), invites.linkFor(c.token()), VnGeo.byCode(c.province()).orElse(null)))) {
                jdbc.sql("UPDATE invitation SET tin1_resent_at = :at WHERE id = :id AND tin1_resent_at IS NULL")
                        .param("at", OffsetDateTime.now(clock)).param("id", c.id()).update();
                continue;
            }
            if (messages.blocker(ZaloMessageService.SCOPE_REAL, Kind.INVITE, c.id(), null, null).isPresent()) {
                continue;
            }
            return resend(c, r.uid());
        }
        return Step.NOTHING;
    }

    private Step resend(Invite c, String uid) {
        String text = inviteText(c);
        int claimed = jdbc.sql("UPDATE invitation SET tin1_resent_at = :at WHERE id = :id AND tin1_resent_at IS NULL")
                .param("at", OffsetDateTime.now(clock)).param("id", c.id()).update();
        if (claimed == 0) {
            return Step.NOTHING;
        }
        Delivery d;
        try {
            d = messages.sendByUid(ZaloMessageService.SCOPE_REAL, Kind.INVITE, c.id(), uid, text, null, null);
        } catch (RuntimeException e) {
            log.warn("Gửi lại Tin 1 báo lỗi: {}", e.getClass().getSimpleName());
            resendUnknown(c, "LOI_HE_THONG");
            return Step.TRIPPED;
        }
        switch (d.status()) {
            case SENT -> {
                recordTouch(c.id(), "SENT");
                sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SENT", "Tin 1 gửi lại sau khi khách đồng ý kết bạn", c.template());
                contacts.event(c.customerId(), c.phone(), "INVITATION_SENT", "Gửi lại Tin 1 sau khi kết bạn");
                return Step.INVITE_SENT;
            }
            case PERSON_ERROR -> {
                String code = d.code() == null ? "LOI_NGUOI" : d.code();
                sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SKIPPED",
                        "Không gửi lại được Tin 1 sau khi kết bạn (mã " + code + "); khách vẫn được xử lý như khách đã kết bạn", c.template());
                return Step.FAILED_ONE;
            }
            case RETRY, BLOCKED -> {
                releaseResend(c);
                return Step.RETRY;
            }
            default -> {
                if (d.certainlyNotSent()) {
                    releaseResend(c);
                } else {
                    resendUnknown(c, d.code());
                }
                return Step.TRIPPED;
            }
        }
    }

    /**
     * Gửi lại Tin 1 cho khách "không rõ đã gửi chưa" mà NGƯỜI đã bấm xếp (cột {@code tin1_retry_requested_at}), đúng một lần mỗi khách, đúng tài khoản
     * đã nhắn khách này, cùng hạn mức ngày, khung giờ, khoảng nghỉ, cầu dao và chế độ thử như Tin 1 thường. Có mã Zalo của khách (zalo_target_uid) thì
     * gửi theo mã, không thì tra theo số rồi gửi; cầu nối từ chối (DUPLICATE) nếu sổ của nó đã có Tin 1 tới mã đó, lúc đó khách coi như đã nhận.
     * Giành chỗ (tin1_retry_at) TRƯỚC khi gọi: không rõ kết quả thì giữ nguyên, KHÔNG tự gửi lại.
     */
    private Step retryUnknownInvite() {
        List<Resend> due = jdbc.sql("""
                        SELECT i.id, i.campaign_id, i.customer_id, c.phone, c.name, c.province, i.token, i.expires_at, k.message_template, i.zalo_target_uid
                        FROM invitation i JOIN customer c ON c.id = i.customer_id
                        JOIN invitation_campaign k ON k.id = i.campaign_id
                        WHERE i.tin1_retry_requested_at IS NOT NULL AND i.tin1_retry_at IS NULL AND i.status = 'FAILED' AND i.sent_channel = :ch
                          AND i.zalo_uid IS NULL AND i.friended_at IS NULL AND i.joined_at IS NULL AND i.inbound_at IS NULL
                          AND i.expires_at > :now AND k.auto_send_approved_at IS NOT NULL
                        """ + testMode.onlyTestSql("c.phone") + " AND " + ZaloAccountContext.sql("i.account_id")
                        + ZaloInboundGate.clearSql("i.customer_id") + " ORDER BY i.tin1_retry_requested_at, i.id LIMIT :n")
                .param("ch", CHANNEL).param("now", OffsetDateTime.now(clock)).param("n", SCAN)
                .query((rs, n) -> new Resend(new Invite(rs.getLong("id"), rs.getLong("campaign_id"), rs.getLong("customer_id"),
                        rs.getString("phone"), rs.getString("name"), rs.getString("province"), rs.getString("token"),
                        rs.getObject("expires_at", OffsetDateTime.class), rs.getString("message_template")), rs.getString("zalo_target_uid")))
                .list();
        for (Resend r : due) {
            Invite c = r.invite();
            if (policy.blocker(c.campaignId()).isPresent()) {
                continue;
            }
            if (!contacts.stillEligible(c.customerId())
                    || InviteService.hasUnresolved(invites.render(c.template(), c.name(), invites.linkFor(c.token()), VnGeo.byCode(c.province()).orElse(null)))) {
                // khách không còn đủ điều kiện liên hệ hoặc mẫu còn chỗ điền chưa thay được: bỏ cuộc lượt gửi lại này, không gửi
                jdbc.sql("UPDATE invitation SET tin1_retry_at = :at WHERE id = :id AND tin1_retry_at IS NULL")
                        .param("at", OffsetDateTime.now(clock)).param("id", c.id()).update();
                continue;
            }
            if (messages.blocker(ZaloMessageService.SCOPE_REAL, Kind.INVITE, c.id(), null, null).isPresent()) {
                continue;
            }
            return retryOne(c, r.uid());
        }
        return Step.NOTHING;
    }

    private Step retryOne(Invite c, String uid) {
        String text = inviteText(c);
        int claimed = jdbc.sql("UPDATE invitation SET tin1_retry_at = :at WHERE id = :id AND tin1_retry_at IS NULL AND status = 'FAILED'")
                .param("at", OffsetDateTime.now(clock)).param("id", c.id()).update();
        if (claimed == 0) {
            return Step.NOTHING;
        }
        Delivery d;
        try {
            d = uid != null
                    ? messages.sendByUid(ZaloMessageService.SCOPE_REAL, Kind.INVITE, c.id(), uid, text, null, null)
                    : messages.sendByPhone(ZaloMessageService.SCOPE_REAL, Kind.INVITE, c.id(), c.phone().replaceAll("\\D", ""), text, null, null);
        } catch (RuntimeException e) {
            log.warn("Gửi lại Tin 1 không rõ báo lỗi: {}", e.getClass().getSimpleName());
            retryUnknown(c, "LOI_HE_THONG");
            return Step.TRIPPED;
        }
        switch (d.status()) {
            case SENT -> {
                markSentAgain(c, d.uid(), false);
                sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SENT", "Tin 1 gửi lại sau khi không rõ lần trước", c.template());
                contacts.event(c.customerId(), c.phone(), "INVITATION_SENT", "Gửi lại Tin 1 (lần trước không rõ kết quả)");
                return Step.INVITE_SENT;
            }
            case PERSON_ERROR -> {
                String code = d.code() == null ? "LOI_NGUOI" : d.code();
                if ("DUPLICATE".equals(code)) {
                    // sổ cầu nối nhớ đã gửi Tin 1 cho mã Zalo này: lần trước đã tới, trả về đúng trạng thái đã gửi, không gửi thêm
                    markSentAgain(c, d.uid(), true);
                    sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SKIPPED",
                            "Cầu nối báo Tin 1 đã tới khách này trước đó, không gửi lại", c.template());
                    return Step.FAILED_ONE;
                }
                if (STRANGER_BLOCKED.equals(code) && d.uid() != null) {
                    jdbc.sql("UPDATE invitation SET status = 'SENT', last_error = NULL WHERE id = :id").param("id", c.id()).update();
                    return strangerBlocked(c, d.uid());
                }
                String reason = "NOT_FOUND".equals(code) ? "Không tìm thấy trên Zalo (số chưa có Zalo hoặc người này không cho tìm bằng số điện thoại)"
                        : "Zalo từ chối gửi lại cho người này (mã " + code + ")";
                jdbc.sql("UPDATE invitation SET last_error = :e WHERE id = :id").param("e", reason).param("id", c.id()).update();
                sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "SKIPPED", reason, c.template());
                return Step.FAILED_ONE;
            }
            case RETRY, BLOCKED -> {
                jdbc.sql("UPDATE invitation SET tin1_retry_at = NULL WHERE id = :id").param("id", c.id()).update();
                return Step.RETRY;
            }
            default -> {
                if (d.certainlyNotSent()) {
                    jdbc.sql("UPDATE invitation SET tin1_retry_at = NULL WHERE id = :id").param("id", c.id()).update();
                } else {
                    retryUnknown(c, d.code());
                }
                return Step.TRIPPED;
            }
        }
    }

    /** Tin 1 đã tới khách (gửi lại xong, hoặc cầu nối báo đã gửi từ trước): đưa lời mời về "đã gửi" để các bước sau (kết bạn, nhóm) chạy như bình thường. */
    private void markSentAgain(Invite c, String uid, boolean alreadyDelivered) {
        jdbc.sql("""
                        UPDATE invitation SET status = 'SENT', last_error = NULL, sent_at = CASE WHEN :dup THEN sent_at ELSE :at END,
                               zalo_target_uid = coalesce(:u, zalo_target_uid)
                        WHERE id = :id AND status = 'FAILED'""")
                .param("dup", alreadyDelivered).param("at", OffsetDateTime.now(clock)).param("u", uid, java.sql.Types.VARCHAR).param("id", c.id()).update();
        recordTouch(c.id(), "SENT");
    }

    /** Không biết lần gửi lại đã đi chưa: giữ chỗ (không bao giờ gửi lại nữa), khách ở lại "không rõ" để người kiểm tra trên Zalo. */
    private void retryUnknown(Invite c, String code) {
        recordTouch(c.id(), "UNKNOWN");
        String reason = "Đã gửi lại một lần nhưng vẫn không rõ tin đã tới chưa (" + (code == null ? "lỗi" : code) + "). Hãy kiểm tra trên Zalo";
        jdbc.sql("UPDATE invitation SET last_error = :e WHERE id = :id").param("e", reason).param("id", c.id()).update();
        sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "FAILED", reason, c.template());
        sends.evaluateAutoStop();
    }

    /** Chỉ dùng khi CHẮC CHẮN chưa chạm Zalo: trả chỗ để nhịp sau thử lại. */
    private void releaseResend(Invite c) {
        jdbc.sql("UPDATE invitation SET tin1_resent_at = NULL WHERE id = :id").param("id", c.id()).update();
    }

    /** Không biết Tin 1 gửi lại đã đi chưa: giữ chỗ (không bao giờ tự gửi lại), ghi để người kiểm tra trên Zalo. Lời mời vẫn là khách đã kết bạn. */
    private void resendUnknown(Invite c, String code) {
        recordTouch(c.id(), "UNKNOWN");
        sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "FAILED",
                "Không rõ Tin 1 gửi lại đã đi chưa (" + (code == null ? "lỗi" : code) + "). Hãy kiểm tra trên Zalo", c.template());
        sends.evaluateAutoStop();
    }

    /** Ghi Tin 1 vào sổ đếm cứng (bước 1) để các tin nhắc tính khoảng cách và trần 3 lần từ một nguồn. */
    private void recordTouch(long invitationId, String outcome) {
        jdbc.sql("""
                        INSERT INTO invitation_touch (invitation_id, step_no, sent_at, outcome) VALUES (:id, 1, :at, :o)
                        ON CONFLICT (invitation_id, step_no) DO UPDATE SET outcome = EXCLUDED.outcome, sent_at = EXCLUDED.sent_at""")
                .param("id", invitationId).param("at", OffsetDateTime.now(clock)).param("o", outcome).update();
    }

    /** Không biết tin đã đi hay chưa: giữ FAILED để người kiểm tra trên Zalo, KHÔNG tự gửi lại. */
    private void failUnknown(Invite c, String code) {
        recordTouch(c.id(), "UNKNOWN");
        String reason = "Không rõ tin đã gửi chưa (" + (code == null ? "lỗi" : code) + "). Hãy kiểm tra trên Zalo rồi xử lý tay";
        jdbc.sql("UPDATE invitation SET status = 'FAILED', last_error = :e WHERE id = :id").param("e", reason).param("id", c.id()).update();
        sends.recordExternal(c.id(), c.campaignId(), c.customerId(), c.phone(), CHANNEL, "FAILED", reason, c.template());
        sends.evaluateAutoStop();
    }

    // ---------- duyệt chiến dịch ----------

    /** Người dùng DUYỆT chiến dịch cho hệ thống tự gửi Tin 1. Chưa duyệt thì không tự gửi gì. */
    public void approveCampaign(long campaignId, String by) {
        int n = jdbc.sql("""
                        UPDATE invitation_campaign SET auto_send_approved_at = now(), auto_send_approved_by = :by,
                               auto_stop_since = CASE WHEN auto_stopped_at IS NOT NULL THEN now() ELSE auto_stop_since END,
                               auto_stopped_at = NULL, auto_stopped_reason = NULL
                        WHERE id = :id AND auto_send_approved_at IS NULL AND archived_at IS NULL""").param("by", by).param("id", campaignId).update();
        if (n == 0 && !campaignExists(campaignId)) {
            throw new ImportException("Không tìm thấy chiến dịch.");
        }
        if (n == 0 && jdbc.sql("SELECT archived_at IS NOT NULL FROM invitation_campaign WHERE id = :id").param("id", campaignId)
                .query(Boolean.class).single()) {
            throw new ImportException("Chiến dịch này đã lưu trữ nên không duyệt tự gửi được. Hãy khôi phục chiến dịch trước.");
        }
        messages.audit("DUYET_CHIEN_DICH", campaignId, by);
    }

    /** Bỏ duyệt: dừng tự gửi cho chiến dịch này ngay (các tin đã gửi giữ nguyên). */
    public void revokeCampaign(long campaignId, String by) {
        int n = jdbc.sql("""
                        UPDATE invitation_campaign SET auto_send_approved_at = NULL, auto_send_approved_by = NULL
                        WHERE id = :id AND auto_send_approved_at IS NOT NULL""").param("id", campaignId).update();
        if (n == 0 && !campaignExists(campaignId)) {
            throw new ImportException("Không tìm thấy chiến dịch.");
        }
        messages.audit("BO_DUYET_CHIEN_DICH", campaignId, by);
    }

    public boolean approved(long campaignId) {
        return jdbc.sql("SELECT auto_send_approved_at IS NOT NULL FROM invitation_campaign WHERE id = :id").param("id", campaignId)
                .query(Boolean.class).optional().orElse(false);
    }

    private boolean campaignExists(long id) {
        return jdbc.sql("SELECT count(*) FROM invitation_campaign WHERE id = :id").param("id", id).query(Long.class).single() > 0;
    }
}
