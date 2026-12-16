package vn.shop.crm.web;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import vn.shop.crm.bot.HandoffService;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.contact.PrivacyService;
import vn.shop.crm.customers.CustomerService;
import vn.shop.crm.customers.Segment;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.CanonicalStatus;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.shipping.StatusMappingService;

import java.util.List;

@Controller
public class DashboardController {

    /** Danh sách "chưa kết bạn" ở Tổng quan chỉ để xem: hiện tối đa chừng này khách, phần còn lại ghi số. */
    private static final int NO_REPLY_LIST_MAX = 20;

    public record ShipmentCount(String carrier, String status, long count) {
    }

    private final JdbcClient jdbc;
    private final CustomerService customers;
    private final ImportService imports;
    private final vn.shop.crm.imports.ExportWindowService exportWindow;
    private final StatusMappingService statuses;
    private final ContactService contacts;
    private final PrivacyService privacy;
    private final InviteService invites;
    private final HandoffService handoffs;
    private final vn.shop.crm.inbox.RefusalReviewService refusals;
    private final vn.shop.crm.inbox.ReplyService replies;
    private final vn.shop.crm.inbox.WarrantyService warranty;
    private final vn.shop.crm.map.WeatherService weather;
    private final vn.shop.crm.invite.GroupService groups;
    private final vn.shop.crm.zalo.ZaloMessageService messages;
    private final vn.shop.crm.advisor.ProposalService proposals;
    private final vn.shop.crm.zalo.ZaloInboundStore inbound;
    private final vn.shop.crm.inbox.SafetyWatch safety;
    private final vn.shop.crm.health.WeeklySummary weekly;
    private final int importRemindDays;

    public DashboardController(JdbcClient jdbc, CustomerService customers, ImportService imports,
                               StatusMappingService statuses, ContactService contacts, PrivacyService privacy,
                               InviteService invites, HandoffService handoffs, vn.shop.crm.inbox.RefusalReviewService refusals,
                               vn.shop.crm.inbox.ReplyService replies, vn.shop.crm.inbox.WarrantyService warranty,
                               vn.shop.crm.map.WeatherService weather, vn.shop.crm.invite.GroupService groups,
                               vn.shop.crm.imports.ExportWindowService exportWindow,
                               vn.shop.crm.zalo.ZaloMessageService messages, vn.shop.crm.advisor.ProposalService proposals,
                               vn.shop.crm.zalo.ZaloInboundStore inbound, vn.shop.crm.inbox.SafetyWatch safety, vn.shop.crm.health.WeeklySummary weekly,
                               @org.springframework.beans.factory.annotation.Value("${app.imports.remind-days:7}") int importRemindDays) {
        this.importRemindDays = importRemindDays;
        this.safety = safety;
        this.weekly = weekly;
        this.messages = messages;
        this.proposals = proposals;
        this.inbound = inbound;
        this.exportWindow = exportWindow;
        this.groups = groups;
        this.weather = weather;
        this.invites = invites;
        this.handoffs = handoffs;
        this.refusals = refusals;
        this.replies = replies;
        this.warranty = warranty;
        this.contacts = contacts;
        this.privacy = privacy;
        this.jdbc = jdbc;
        this.customers = customers;
        this.imports = imports;
        this.statuses = statuses;
    }

    @GetMapping("/login")
    public String login() {
        return "login";
    }

    @GetMapping("/")
    public String home(Model model) {
        var bySegment = customers.countBySegment();
        List<ShipmentCount> shipments = jdbc.sql("""
                        SELECT carrier, canonical_status, count(*) AS n FROM shipment
                        GROUP BY carrier, canonical_status ORDER BY carrier, canonical_status""")
                .query((rs, i) -> new ShipmentCount(Carrier.valueOf(rs.getString("carrier")).label(),
                        CanonicalStatus.valueOf(rs.getString("canonical_status")).label(), rs.getLong("n")))
                .list();
        long totalShipments = shipments.stream().mapToLong(ShipmentCount::count).sum();
        model.addAttribute("oneTime", bySegment.get(Segment.ONE_TIME));
        model.addAttribute("repeat", bySegment.get(Segment.REPEAT));
        model.addAttribute("none", bySegment.get(Segment.NO_SUCCESSFUL_PURCHASE));
        model.addAttribute("review", customers.countNeedsReview());
        model.addAttribute("contact", contacts.stats());
        model.addAttribute("invites", invites.stats());
        model.addAttribute("friend", invites.friendStats());
        model.addAttribute("overdueDays", invites.overdueDays());
        model.addAttribute("noReplyDays", invites.noReplyDays());
        var noReplyAll = invites.noReplyQueue();
        model.addAttribute("noReplyList", noReplyAll.stream().limit(NO_REPLY_LIST_MAX).toList());
        model.addAttribute("noReplyMore", Math.max(0, noReplyAll.size() - NO_REPLY_LIST_MAX));
        model.addAttribute("handoffOpen", handoffs.openCount() + replies.openCount() + warranty.openCount() + inbound.stuckCount());
        model.addAttribute("safetyOpen", safety.openCount());
        model.addAttribute("weeklyUnusual", weekly.summary().unusual().stream().limit(3).toList());
        model.addAttribute("refusalHeld", refusals.heldCount());
        model.addAttribute("privacyOpen", privacy.openCount());
        model.addAttribute("privacyOverdue", privacy.overdueCount());
        model.addAttribute("unmapped", statuses.unmapped().size());
        model.addAttribute("shipments", shipments);
        model.addAttribute("totalShipments", totalShipments);
        var openGroups = groups.list().stream()
                .filter(g -> g.status() == vn.shop.crm.invite.GroupStatus.OPEN && g.hasLink()).toList();
        model.addAttribute("freeSpots", openGroups.stream().mapToInt(vn.shop.crm.invite.GroupService.Group::spotsLeft).sum());
        model.addAttribute("groupsNeedRecount", openGroups.stream()
                .filter(vn.shop.crm.invite.GroupService.Group::needsRecount).count());
        // Shop đã chuyển hẳn sang J&T: không nhắc nhập file Viettel Post nữa (rà soát 15/12/2026, việc 14).
        model.addAttribute("exportDue", exportWindow.overdue().stream().filter(a -> a.carrier() != Carrier.VIETTEL_POST).toList());
        // Tự gửi (D18) và đề xuất của AI (D21): trạng thái công tắc, số khách đã nhắn hôm nay so với hạn mức, số chiến dịch đã duyệt tự gửi.
        model.addAttribute("msg", messages.quota());
        // Thẻ tổng quan đếm MỌI tài khoản và so với trần chung (D23), đúng với cổng chặn thật ở ZaloMessageService.blocker.
        model.addAttribute("msgTotalUsed", messages.usedTodayAllAccounts());
        model.addAttribute("msgTotalCap", messages.totalDaily());
        model.addAttribute("autoCampaigns", jdbc.sql("SELECT count(*) FROM invitation_campaign WHERE auto_send_approved_at IS NOT NULL")
                .query(Long.class).single());
        model.addAttribute("proposalsOpen", proposals.open().size());
        model.addAttribute("importRemindDays", importRemindDays);
        // Áo điều hòa chỉ bán khi nóng: Tổng quan chỉ nhắc nóng bất thường, không nhắc lạnh (việc 14). Bản đồ vẫn hiện đủ.
        model.addAttribute("weatherAlerts", weather.alerts().stream()
                .filter(a -> a.kind() == vn.shop.crm.map.WeatherService.Kind.HOT).toList());
        var recentBatches = imports.list();
        model.addAttribute("batches", recentBatches.stream().limit(5).toList());
        model.addAttribute("lastImport", recentBatches.stream().filter(ImportService.BatchSummary::committed).findFirst().orElse(null));
        return "dashboard";
    }
}
