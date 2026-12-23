package vn.shop.crm.web;

import org.springframework.stereotype.Component;
import vn.shop.crm.assistant.AssistantToken;
import vn.shop.crm.assistant.AssistantTokenController;
import vn.shop.crm.bot.HandoffService;
import vn.shop.crm.contact.PrivacyService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.security.HubLogin;
import vn.shop.crm.shipping.StatusMappingService;
import vn.shop.crm.zalo.ZaloAutoService;

import java.util.ArrayList;
import java.util.List;

/**
 * Thanh bên trái chia nhóm (thiết kế Penpot đã duyệt). Số "việc cần làm" chỉ được tính khi mẫu trang gọi
 * {@code @navMenu.groups(navKey)}, tức là chỉ trên các trang đã đăng nhập có thanh bên.
 */
@Component("navMenu")
public class NavMenu {

    public record Item(String label, String url, String key, long badge, boolean active) {
        public boolean hasBadge() {
            return badge > 0;
        }
    }

    /** {@code collapsible}: nhóm hiếm dùng, gập trong menu (tự mở khi mục đang xem nằm trong đó); {@code badge} là tổng việc của cả nhóm. */
    public record Group(String title, List<Item> items, boolean collapsible) {
        public Group(String title, List<Item> items) {
            this(title, items, false);
        }

        public boolean hasActive() {
            return items.stream().anyMatch(Item::active);
        }

        public long badge() {
            return items.stream().mapToLong(Item::badge).sum();
        }
    }

    private final HandoffService handoffs;
    private final PrivacyService privacy;
    private final StatusMappingService statuses;
    private final ZaloAutoService zalo;
    private final InviteService invites;
    private final vn.shop.crm.inbox.RefusalReviewService refusals;
    private final vn.shop.crm.inbox.ReplyService replies;
    private final vn.shop.crm.inbox.WarrantyService warranty;
    private final vn.shop.crm.zalo.ZaloHealthService zaloHealth;
    private final vn.shop.crm.advisor.ProposalService proposals;
    private final vn.shop.crm.zalo.ZaloInboundStore inbound;
    private final HubLogin hub;
    private final AssistantToken assistant;

    public NavMenu(HandoffService handoffs, PrivacyService privacy, StatusMappingService statuses, ZaloAutoService zalo,
                   InviteService invites, vn.shop.crm.inbox.RefusalReviewService refusals, vn.shop.crm.inbox.ReplyService replies,
                   vn.shop.crm.inbox.WarrantyService warranty, vn.shop.crm.zalo.ZaloHealthService zaloHealth,
                   vn.shop.crm.advisor.ProposalService proposals, vn.shop.crm.zalo.ZaloInboundStore inbound, HubLogin hub, AssistantToken assistant) {
        this.assistant = assistant;
        this.hub = hub;
        this.inbound = inbound;
        this.proposals = proposals;
        this.warranty = warranty;
        this.zaloHealth = zaloHealth;
        this.refusals = refusals;
        this.replies = replies;
        this.invites = invites;
        this.handoffs = handoffs;
        this.privacy = privacy;
        this.statuses = statuses;
        this.zalo = zalo;
    }

    /** Khóa mục đang mở: đường dẫn; trang một khách (/customers/{id}) tô sáng mục Khách hàng. */
    public static String keyOf(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        if (path.matches("/customers/\\d+")) {
            return "/customers";
        }
        if (path.startsWith("/advisor/")) {
            return "/advisor";
        }
        return path;
    }

    /** Số đề xuất AI đang chờ, hiện trên tab "Đề xuất của AI" của trang chiến dịch. */
    public long proposalBadge() {
        return proposals.open().size();
    }

    /** Trang con nằm dưới một mục menu cha (tab của trang cha) thì tô sáng mục cha. */
    static String highlightKey(String key) {
        if (key.equals("/advisor")) {
            return "/campaigns";
        }
        if (key.equals("/zalo/groups")) {
            return "/groups";
        }
        return key;
    }

    public List<Group> groups(String currentKey) {
        String key = highlightKey(currentKey == null ? "/" : currentKey);
        long handoffOpen = handoffs.openCount() + refusals.heldCount() + replies.openCount() + warranty.openCount() + inbound.stuckCount();
        long privacyOpen = privacy.openCount();
        long unmapped = statuses.unmapped().size();
        // Ba nhóm theo mức dùng (kế hoạch giao diện 24/11/2026): việc hằng ngày, chiến dịch, cài đặt; nhóm "Khác" gập.
        // "Đề xuất của AI", "Chờ vào nhóm" và "Lô nhắn hôm nay" là tab của trang chiến dịch hoặc trang nhóm (địa chỉ cũ vẫn dùng được).
        List<Item> daily = new ArrayList<>(List.of(
                        item("Tổng quan", "/", "/", 0, key),
                        // 16/12/2026 (chủ dự án): gộp "Việc cần người thật xử lý" vào "Lịch sử tin nhắn" thành một trang; /handoffs chuyển sang đây.
                        item("Tin nhắn khách", "/zalo/chat", "/zalo/chat", handoffOpen, key),
                        item("Khách hàng", "/customers", "/customers", 0, key),
                        item("Nhập đơn", "/imports", "/imports", 0, key)));
        if (hub.enabled()) {
            daily.add(2, item("Hộp thư chung", HubLogin.OPEN_PATH, HubLogin.OPEN_PATH, 0, key));
        }
        List<Item> other = new ArrayList<>(List.of(
                        item("Yêu cầu của khách", "/privacy", "/privacy", privacyOpen, key),
                        item("Trạng thái đơn", "/status-mappings", "/status-mappings", unmapped, key),
                        item("In giấy giới thiệu", "/print", "/print", 0, key),
                        // Trợ lý trong nhóm (/bot) đóng băng, ngoài phạm vi: bỏ khỏi menu (rà soát 15/12/2026, việc 14). Trang vẫn mở được bằng địa chỉ.
                        item("Bản đồ khách", "/map", "/map", 0, key),
                        // 18/12/2026 (chủ dự án): khách và sản phẩm gian hàng TikTok, tách riêng khỏi khách mời Zalo.
                        item("Sản phẩm TikTok", "/tiktok/products", "/tiktok/products", 0, key),
                        item("Khách TikTok", "/tiktok/buyers", "/tiktok/buyers", 0, key)));
        if (assistant.enabled()) {
            other.add(item("Trợ lý Claude trên PC", AssistantTokenController.PATH, AssistantTokenController.PATH, 0, key));
        }
        return List.of(
                new Group("Hằng ngày", List.copyOf(daily)),
                new Group("Chiến dịch", List.of(
                        item("Chiến dịch mời", "/campaigns", "/campaigns", proposals.open().size(), key),
                        item("Nhóm Zalo", "/groups", "/groups", invites.friendStats().readyToAdd(), key),
                        item("Hiệu quả chiến dịch", "/performance", "/performance", 0, key))),
                new Group("Cài đặt", List.of(
                        // Luôn hiện (D18): đây là trung tâm điều khiển tự gửi; khi bộ nối tắt, trang chỉ báo "đang tắt".
                        item("Zalo tài khoản phụ", "/zalo", "/zalo", zalo.attentionCount() + zaloHealth.openCriticalCount(), key),
                        item("Trợ lý AI trả lời khách", "/zalo/reply", "/zalo/reply", 0, key),
                        item("Báo cáo sức khỏe", "/health-report", "/health-report", 0, key))),
                new Group("Khác", List.copyOf(other), true));
    }

    private static Item item(String label, String url, String itemKey, long badge, String current) {
        // /zalo/reply và /zalo/chat có mục riêng trên menu nên không tô sáng thêm mục /zalo.
        boolean underItem = !"/".equals(itemKey) && current.startsWith(itemKey + "/")
                && !("/zalo".equals(itemKey) && (current.startsWith("/zalo/reply") || current.startsWith("/zalo/chat")));
        boolean active = itemKey.equals(current) || underItem;
        return new Item(label, url, itemKey, badge, active);
    }
}
