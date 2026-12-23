package vn.shop.crm.invite;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;

/** Chiến dịch mời: tạo lô nhỏ, xem lời mời và lượt bấm, tạm dừng tất cả. Mốc 1C chưa gửi tin cho ai. */
@Controller
public class CampaignController {

    private final InviteService invites;
    private final ContactService contacts;
    private final AppSettings settings;
    private final vn.shop.crm.zalo.ZaloInviteSender autoSender;
    private final vn.shop.crm.zalo.ZaloMessageService messages;
    private final vn.shop.crm.zalo.ZaloQueueView queueView;
    private final vn.shop.crm.zalo.ZaloCampaignIntake intake;
    private final vn.shop.crm.zalo.CampaignPolicy policy;
    private final CampaignSteps steps;
    private final vn.shop.crm.zalo.CampaignAutoStop autoStop;
    private final vn.shop.crm.inbox.ComebackService comebacks;
    private final vn.shop.crm.zalo.ManualAttention attention;
    private final vn.shop.crm.zalo.Tin1HistoryCheck historyCheck;
    private final CampaignArchive archive;
    private final vn.shop.crm.zalo.CampaignFriendReconciliation friendReconciliation;
    private final vn.shop.crm.zalo.CampaignReconciliationView reconciliationView;

    private final CampaignFilterForm filterForm;

    public CampaignController(CampaignFilterForm filterForm, InviteService invites, ContactService contacts, AppSettings settings,
                              vn.shop.crm.zalo.ZaloInviteSender autoSender, vn.shop.crm.zalo.ZaloMessageService messages,
                              vn.shop.crm.zalo.ZaloCampaignIntake intake, vn.shop.crm.zalo.CampaignPolicy policy,
                              CampaignSteps steps, vn.shop.crm.zalo.CampaignAutoStop autoStop,
                              vn.shop.crm.inbox.ComebackService comebacks,
                              vn.shop.crm.zalo.ZaloQueueView queueView, CampaignArchive archive, vn.shop.crm.zalo.ManualAttention attention, vn.shop.crm.zalo.Tin1HistoryCheck historyCheck,
                              vn.shop.crm.zalo.CampaignFriendReconciliation friendReconciliation,
                              vn.shop.crm.zalo.CampaignReconciliationView reconciliationView, vn.shop.crm.advisor.ProposalService proposals,
                              vn.shop.crm.contact.CampaignPreview preview) {
        this.preview = preview;
        this.proposals = proposals;
        this.friendReconciliation = friendReconciliation;
        this.reconciliationView = reconciliationView;
        this.filterForm = filterForm;
        this.attention = attention;
        this.historyCheck = historyCheck;
        this.archive = archive;
        this.comebacks = comebacks;
        this.autoStop = autoStop;
        this.steps = steps;
        this.intake = intake;
        this.policy = policy;
        this.invites = invites;
        this.contacts = contacts;
        this.settings = settings;
        this.autoSender = autoSender;
        this.messages = messages;
        this.queueView = queueView;
    }

    private final vn.shop.crm.advisor.ProposalService proposals;
    private final vn.shop.crm.contact.CampaignPreview preview;

    @GetMapping("/campaigns")
    public String list(@RequestParam(defaultValue = "ds") String tab, @RequestParam(defaultValue = "false") boolean luutru,
                       @RequestParam(required = false) Long proposal, Model model) {
        // "moi" = tab tạo chiến dịch; mọi giá trị khác về danh sách (tab mặc định).
        model.addAttribute("tab", "moi".equals(tab) ? "moi" : "ds");
        var all = invites.campaigns();
        model.addAttribute("campaigns", luutru ? all : all.stream().filter(c -> !c.archived()).toList());
        model.addAttribute("showArchived", luutru);
        model.addAttribute("archivedCount", all.stream().filter(InviteService.Campaign::archived).count());
        model.addAttribute("stats", invites.stats());
        model.addAttribute("offerPhrase", invites.offerPhrase());
        model.addAttribute("contact", contacts.stats());
        // "Đã duyệt" gồm cả khách đã mời; số khách CÒN mời được là số chưa từng mời (báo cáo rà soát 15/12, T3).
        model.addAttribute("notInvitedTotal", contacts.countEligibleNotInvited(""));
        model.addAttribute("paused", settings.paused());
        model.addAttribute("pausedReason", settings.pausedReason());
        model.addAttribute("maxBatch", invites.maxBatch());
        model.addAttribute("maxCampaign", invites.maxCampaign());
        model.addAttribute("areaGroups", vn.shop.crm.customers.CustomerController.areaGroups());
        model.addAttribute("regionCounts", java.util.Arrays.stream(vn.shop.crm.geo.Region.values())
                .map(r -> new RegionAvailable(vn.shop.crm.geo.GeoArea.region(r).code(), r.label(),
                        contacts.countEligibleNotInvited(vn.shop.crm.geo.GeoArea.region(r).code()))).toList());
        model.addAttribute("unknownAvailable", contacts.countEligibleNotInvited(vn.shop.crm.geo.GeoArea.UNKNOWN));
        model.addAttribute("defaultTemplate", invites.defaultTemplate());
        model.addAttribute("pinnableGroups", invites.pinnableGroups());
        filterForm.addOptions(model);
        model.addAttribute("prefill", "moi".equals(tab) && proposal != null ? prefill(proposal) : null);
        return "campaigns";
    }

    /** Các ô của form tạo chiến dịch được điền sẵn từ một đề xuất của AI còn chờ quyết định (chỉ điền, chưa tạo gì). */
    public record Prefill(long proposalId, String title, String name, String area, int count, int expiresDays, String valuesJson, String schedule) {
    }

    private Prefill prefill(long proposalId) {
        return proposals.openProposal(proposalId).map(p -> {
            var f = p.fullFilter();
            String schedule = "từ " + p.startOn().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    + ", khung giờ " + p.windowFrom() + " đến " + p.windowTo()
                    + ", tối đa " + p.dailyCap() + " khách mỗi ngày";
            return new Prefill(p.id(), p.title(), p.title().length() <= 100 ? p.title() : p.title().substring(0, 100), p.area(),
                    Math.min(p.batchSize(), invites.maxCampaign()), proposals.defaultExpiresDays(p),
                    CampaignTemplates.valuesJson(f), schedule);
        }).orElse(null);
    }

    /** Số khách đã duyệt, chưa từng được mời, ở một miền: để chọn khu vực khi tạo chiến dịch. */
    public record RegionAvailable(String code, String label, long count) {
    }

    @PostMapping("/campaigns")
    public String create(@RequestParam String name, @RequestParam(required = false) String template,
                         @RequestParam(defaultValue = "14") int expiresDays, @RequestParam int count,
                         @RequestParam(required = false) String area,
                         @RequestParam(required = false) Long proposalId,
                         @RequestParam(required = false) Long pinnedGroupId,
                         @RequestParam org.springframework.util.MultiValueMap<String, String> all, RedirectAttributes redirect) {
        var filter = filterForm.parse(all);
        long id = proposalId == null
                ? invites.createCampaign(name, template, expiresDays, count, area, filter, pinnedGroupId)
                : proposals.approveEdited(proposalId, ContactService.actor(), new vn.shop.crm.advisor.ProposalService.Edit(name.strip(), template, expiresDays, count, area, filter));
        redirect.addFlashAttribute("flash", "Đã tạo chiến dịch. Chưa có tin nào được gửi: hãy xem lại lịch và số lần gửi, "
                + "rồi duyệt cho hệ thống tự gửi ở tab \"Tổng quan và lời mời\".");
        return "redirect:/campaigns/" + id;
    }

    /** Cách nhận biết đơn đổi (chữ nằm trong mã đơn, tên hàng hoặc trạng thái gốc); để trống cả ba là tắt. */
    @PostMapping("/campaigns/exchange-markers")
    public String saveExchangeMarkers(@RequestParam(required = false) String orderRef, @RequestParam(required = false) String goods,
                                      @RequestParam(required = false) String status, RedirectAttributes redirect) {
        filterForm.saveMarkers(orderRef, goods, status, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã lưu cách nhận biết đơn đổi.");
        return "redirect:/campaigns?tab=moi";
    }

    /** Lưu bộ lọc đang điền ở form thành mẫu (chỉ bộ lọc và thứ tự lấy khách, không khách, không nội dung tin). */
    @PostMapping("/campaigns/templates")
    public String saveFilterTemplate(@RequestParam(required = false) String templateName,
                                     @RequestParam org.springframework.util.MultiValueMap<String, String> all, RedirectAttributes redirect) {
        filterForm.saveTemplate(templateName, all, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã lưu mẫu. Mẫu nằm ở mục \"Bắt đầu từ mẫu\" của form tạo chiến dịch.");
        return "redirect:/campaigns?tab=moi";
    }

    @PostMapping("/campaigns/templates/{id}/delete")
    public String deleteFilterTemplate(@PathVariable long id, RedirectAttributes redirect) {
        filterForm.deleteTemplate(id);
        redirect.addFlashAttribute("flash", "Đã xóa mẫu.");
        return "redirect:/campaigns?tab=moi";
    }

    /** Chủ shop soạn mẫu tin mặc định trên trang quản trị (để trống = dùng lại mẫu có sẵn). */
    @PostMapping("/campaigns/default-template")
    public String saveTemplate(@RequestParam(required = false) String template, RedirectAttributes redirect) {
        invites.saveDefaultTemplate(template);
        redirect.addFlashAttribute("flash", "Đã lưu nội dung tin mặc định. Chiến dịch mới sẽ dùng nội dung này.");
        return "redirect:/campaigns?tab=moi";
    }

    /** Các tab của trang chi tiết chiến dịch (D21 PR 8). Mỗi cài đặt nằm ở đúng một tab; mặc định là tab đầu. */
    public record Tab(String key, String label) {
    }

    static final java.util.List<Tab> TABS = java.util.List.of(
            new Tab("tong-quan", "Tổng quan và lời mời"), new Tab("lich", "Lịch và điều kiện gửi"),
            new Tab("tin", "Chuỗi tin"), new Tab("nhom", "Nhóm Zalo và khách quay lại"), new Tab("can-xu-ly", "Cần xử lý tay"),
            new Tab("doi-chieu", "Đối chiếu Zalo"));

    /** Tab được chọn: tham số {@code tab}, hoặc tab vừa lưu (gửi qua thuộc tính flash để địa chỉ chuyển hướng không đổi); lạ thì về tab đầu. */
    private static String pickTab(String param, Model model, java.util.List<Tab> tabs) {
        Object flash = model.asMap().get("tab");
        for (String candidate : new String[]{param, flash instanceof String f ? f : null}) {
            if (candidate != null && tabs.stream().anyMatch(t -> t.key().equals(candidate))) {
                return candidate;
            }
        }
        return tabs.get(0).key();
    }

    @GetMapping("/campaigns/{id}")
    public String detail(@PathVariable long id, @RequestParam(required = false) String tab,
                         @RequestParam(defaultValue = "0") int reconciliationPage,
                         jakarta.servlet.http.HttpServletRequest request, Model model) {
        boolean canReconcile = request.isUserInRole("OWNER");
        var visibleTabs = TABS.stream().filter(t -> canReconcile || !"doi-chieu".equals(t.key())).toList();
        model.addAttribute("tabs", visibleTabs);
        model.addAttribute("tab", pickTab(tab, model, visibleTabs));
        var campaign = invites.campaign(id).orElseThrow(() -> new ImportException("Không tìm thấy chiến dịch."));
        model.addAttribute("campaign", campaign);
        model.addAttribute("attentionCount", attention.count(id));
        if ("doi-chieu".equals(model.asMap().get("tab"))) {
            model.addAttribute("reconcileAccounts", friendReconciliation.accounts(id));
            model.addAttribute("reconcileRows", reconciliationView.rows(id, reconciliationPage));
            return "campaign-detail";
        }
        var filter = invites.campaignFilter(id);
        model.addAttribute("filterLines", filter.describe());
        // Tóm tắt khách còn khớp bộ lọc (cùng mảnh với thẻ đề xuất và Bước 3); chỉ tính ở tab Tổng quan, lỗi đếm thì bỏ phần này.
        model.addAttribute("summary", "tong-quan".equals(model.asMap().get("tab")) ? summaryOf(campaign, filter) : null);
        model.addAttribute("filterPick", filter.pickLabel());
        model.addAttribute("rows", invites.invitations(id, campaign.template()));
        model.addAttribute("paused", settings.paused());
        model.addAttribute("joinGroups", invites.joinableGroups());
        model.addAttribute("pinnedGroup", invites.pinnedGroup(id).orElse(null));
        model.addAttribute("pinnableGroups", invites.pinnableGroups());
        model.addAttribute("pinnedWaiting", invites.waitingForGroup(id));
        model.addAttribute("autoApproved", autoSender.approved(id));
        model.addAttribute("autoSwitch", messages.enabled());
        model.addAttribute("queue", queueView.preview());
        model.addAttribute("intake", intake.status(id));
        var raw = policy.load(id);
        model.addAttribute("sched", raw);
        model.addAttribute("schedEffective", policy.effective(raw));
        model.addAttribute("plan", steps.plan(id));
        model.addAttribute("progress", steps.progress(id));
        model.addAttribute("maxTouches", CampaignSteps.MAX_TOUCHES);
        model.addAttribute("minGapDays", CampaignSteps.MIN_GAP_DAYS);
        model.addAttribute("stopFooter", CampaignSteps.STOP_FOOTER);
        model.addAttribute("offerPhrase", invites.offerPhrase());
        model.addAttribute("campaignFollowsOffer", vn.shop.crm.common.GroupOffer.usesSlot(campaign.template()));
        model.addAttribute("multiTemplate", InviteService.MULTI_TEMPLATE);
        model.addAttribute("attention", "can-xu-ly".equals(model.asMap().get("tab")) ? attention.rows(id) : java.util.List.of());
        model.addAttribute("historyPending", "can-xu-ly".equals(model.asMap().get("tab")) ? historyCheck.pendingInCampaign(id) : 0L);
        model.addAttribute("autoRetry", historyCheck.autoRetry());
        model.addAttribute("retryInviteCount", "can-xu-ly".equals(model.asMap().get("tab")) ? attention.retryInviteCount(id) : 0L);
        model.addAttribute("friendAsk", steps.friendAskMessage(id));
        model.addAttribute("friendAskDefault", vn.shop.crm.zalo.ZaloFriendAskSender.DEFAULT_TEXT);
        model.addAttribute("friendAskMax", vn.shop.crm.zalo.ZaloFriendAskSender.MAX_TEXT);
        model.addAttribute("extra", policy.loadExtra(id));
        model.addAttribute("comebackOwn", comebacks.campaignMode(id));
        model.addAttribute("comebackSystem", comebacks.mode());
        model.addAttribute("comebackModes", vn.shop.crm.inbox.ComebackService.Mode.values());
        model.addAttribute("sysStopPct", vn.shop.crm.zalo.CampaignAutoStop.SYSTEM_PCT);
        model.addAttribute("minStopSent", vn.shop.crm.zalo.CampaignAutoStop.MIN_SENT);
        model.addAttribute("stoppedReason", autoStop.stoppedReason(id).orElse(null));
        model.addAttribute("schedBlock", policy.blocker(id).map(vn.shop.crm.zalo.CampaignPolicy.Block::label).orElse(null));
        return "campaign-detail";
    }

    private vn.shop.crm.contact.CampaignPreview.Result summaryOf(InviteService.Campaign campaign, vn.shop.crm.contact.CustomerFilter filter) {
        try {
            var r = preview.preview(campaign.geoScope(), 0, filter);
            return r.ok() ? r : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @GetMapping("/campaigns/{id}/reconcile/{account}")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<vn.shop.crm.zalo.CampaignFriendReconciliation.Status> friendReadStatus(
            @PathVariable long id, @PathVariable long account) {
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(friendReconciliation.status(id, account));
    }

    @PostMapping("/campaigns/{id}/reconcile/{account}")
    public String readFriends(@PathVariable long id, @PathVariable long account) {
        friendReconciliation.start(id, account);
        return "redirect:/campaigns/" + id + "?tab=doi-chieu";
    }

    @PostMapping("/campaigns/{id}/reconcile/{account}/cancel")
    public String cancelFriendRead(@PathVariable long id, @PathVariable long account, @RequestParam long job,
                                   @RequestParam(defaultValue = "false") boolean confirmed) {
        if (!confirmed) {
            throw new ImportException("Hãy xác nhận hủy phần lời mời chưa đọc.");
        }
        friendReconciliation.cancel(id, account, job);
        return "redirect:/campaigns/" + id + "?tab=doi-chieu";
    }

    /**
     * Lịch và nhịp RIÊNG của chiến dịch (D21 PR 4): chỉ làm chặt hơn trần hệ thống, để trống là theo hệ thống.
     * Nút "Theo hệ thống" (reset) xóa hết giá trị riêng.
     */
    @PostMapping("/campaigns/{id}/schedule")
    public String saveSchedule(@PathVariable long id, @RequestParam(required = false) String startOn,
                               @RequestParam(required = false) String endOn, @RequestParam(required = false) String windowFrom,
                               @RequestParam(required = false) String windowTo, @RequestParam(required = false) String dailyCap,
                               @RequestParam(required = false) String gapSeconds, @RequestParam(defaultValue = "false") boolean reset,
                               RedirectAttributes redirect) {
        invites.campaign(id).orElseThrow(() -> new ImportException("Không tìm thấy chiến dịch."));
        var raw = reset ? vn.shop.crm.zalo.CampaignPolicy.Raw.NONE
                : new vn.shop.crm.zalo.CampaignPolicy.Raw(date(startOn, "Ngày bắt đầu"), null,
                time(windowFrom, "Giờ bắt đầu"), time(windowTo, "Giờ kết thúc"), number(dailyCap, "Hạn mức ngày"),
                number(gapSeconds, "Khoảng nghỉ"));
        policy.save(id, raw, ContactService.actor());
        redirect.addFlashAttribute("tab", "lich");
        redirect.addFlashAttribute("flash", reset
                ? "Đã bỏ lịch và nhịp riêng: chiến dịch theo cài đặt chung của hệ thống."
                : "Đã lưu lịch và nhịp riêng. Các giới hạn chung của hệ thống vẫn áp dụng thêm.");
        return "redirect:/campaigns/" + id;
    }

    /**
     * Điều kiện gửi riêng thêm (D21 PR 4): ngày trong tuần được gửi, hoãn khi mưa lớn, ngưỡng tự dừng khi khách từ chối nhiều.
     * Chỉ làm chặt hơn hệ thống. Nút "Theo hệ thống" (reset) xóa hết.
     */
    @PostMapping("/campaigns/{id}/rules")
    public String saveRules(@PathVariable long id, @RequestParam(required = false) java.util.List<Integer> days,
                            @RequestParam(defaultValue = "false") boolean holdOnRain, @RequestParam(required = false) String stopPct,
                            @RequestParam(defaultValue = "false") boolean reset, RedirectAttributes redirect) {
        invites.campaign(id).orElseThrow(() -> new ImportException("Không tìm thấy chiến dịch."));
        var extra = reset ? vn.shop.crm.zalo.CampaignPolicy.Extra.NONE
                : new vn.shop.crm.zalo.CampaignPolicy.Extra(vn.shop.crm.zalo.CampaignPolicy.Extra.maskOf(
                        days == null ? java.util.List.of() : days), holdOnRain, number(stopPct, "Ngưỡng tự dừng"));
        policy.saveExtra(id, extra, ContactService.actor());
        redirect.addFlashAttribute("tab", "lich");
        redirect.addFlashAttribute("flash", reset
                ? "Đã bỏ điều kiện gửi riêng: chiến dịch theo cài đặt chung của hệ thống."
                : "Đã lưu điều kiện gửi riêng. Các giới hạn chung của hệ thống vẫn áp dụng thêm.");
        return "redirect:/campaigns/" + id;
    }

    /** Ghim một nhóm Zalo cố định cho chiến dịch (hoặc bỏ ghim khi để trống): khách của chiến dịch chỉ được thêm vào đúng nhóm đó. */
    @PostMapping("/campaigns/{id}/pinned-group")
    public String savePinnedGroup(@PathVariable long id, @RequestParam(required = false) Long groupId, RedirectAttributes redirect) {
        invites.pinGroup(id, groupId);
        messages.audit("NHOM_CO_DINH_CHIEN_DICH", id, ContactService.actor());
        redirect.addFlashAttribute("tab", "nhom");
        redirect.addFlashAttribute("flash", groupId == null
                ? "Đã bỏ nhóm cố định: khách chưa được xếp nhóm của chiến dịch này sẽ được xếp theo khu vực như thường."
                : "Đã ghim nhóm cố định. Khách chưa được xếp nhóm của chiến dịch này chỉ được thêm vào đúng nhóm đó; khách đã vào nhóm khác giữ nguyên.");
        return "redirect:/campaigns/" + id;
    }

    /**
     * Khách từng từ chối nhưng tự nhắn lại muốn mua (D21 PR 7): mức RIÊNG của chiến dịch. Chỉ làm chặt hơn mức chung của hệ thống
     * (mức có hiệu lực luôn là mức thấp hơn); để trống là theo hệ thống.
     */
    @PostMapping("/campaigns/{id}/comeback")
    public String saveComeback(@PathVariable long id, @RequestParam(required = false) String mode, RedirectAttributes redirect) {
        invites.campaign(id).orElseThrow(() -> new ImportException("Không tìm thấy chiến dịch."));
        comebacks.saveCampaignMode(id, vn.shop.crm.inbox.ComebackService.Mode.ofCampaign(mode), ContactService.actor());
        messages.audit("KHACH_QUAY_LAI_CHIEN_DICH", id, ContactService.actor());
        redirect.addFlashAttribute("tab", "nhom");
        redirect.addFlashAttribute("flash", "Đã lưu cách xử lý khách từng từ chối nhắn lại của chiến dịch. Mức chung của hệ thống vẫn áp dụng thêm (lấy mức thấp hơn).");
        return "redirect:/campaigns/" + id;
    }

    /** Số lần gửi mời (1 đến 3) và nội dung, khoảng cách các tin nhắc. PR 5a: chỉ lưu và kiểm, chưa có gì gửi tin nhắc. */
    @PostMapping("/campaigns/{id}/touches")
    public String saveTouches(@PathVariable long id, @RequestParam(defaultValue = "1") int touches,
                              @RequestParam(required = false) String text2, @RequestParam(required = false) String gap2,
                              @RequestParam(required = false) String text3, @RequestParam(required = false) String gap3,
                              RedirectAttributes redirect) {
        if (touches < 1 || touches > CampaignSteps.MAX_TOUCHES) {
            throw new ImportException("Số lần gửi phải từ 1 đến " + CampaignSteps.MAX_TOUCHES + ".");
        }
        var list = new java.util.ArrayList<CampaignSteps.Step>();
        if (touches >= 2) {
            list.add(new CampaignSteps.Step(2, text2, java.util.Objects.requireNonNullElse(number(gap2, "Khoảng cách lần 2"), 0)));
        }
        if (touches >= 3) {
            list.add(new CampaignSteps.Step(3, text3, java.util.Objects.requireNonNullElse(number(gap3, "Khoảng cách lần 3"), 0)));
        }
        steps.saveFollowups(id, list, ContactService.actor());
        redirect.addFlashAttribute("tab", "tin");
        redirect.addFlashAttribute("flash", touches == 1
                ? "Chiến dịch gửi mời 1 lần."
                : "Đã lưu: chiến dịch gửi mời " + touches + " lần. Lưu ý: hệ thống CHƯA tự gửi tin nhắc (phần gửi làm ở bước sau); hiện chỉ lưu cấu hình.");
        return "redirect:/campaigns/" + id;
    }

    /** Sửa nội dung Tin 1 (chỉ khi chưa gửi cho khách nào của chiến dịch). */
    @PostMapping("/campaigns/{id}/first-message")
    public String saveFirstMessage(@PathVariable long id, @RequestParam String template, RedirectAttributes redirect) {
        steps.saveFirstMessage(id, template, ContactService.actor());
        redirect.addFlashAttribute("tab", "tin");
        redirect.addFlashAttribute("flash", "Đã lưu nội dung Tin 1 của chiến dịch.");
        return "redirect:/campaigns/" + id;
    }

    /** Tab "Cần xử lý tay": gửi lại lời mời kết bạn MỘT lần cho khách "chưa rõ đã gửi chưa" (trả về hàng chờ, không gọi Zalo ngay). */
    @PostMapping("/campaigns/{id}/attention/{invitationId}/resend-friend")
    public String resendFriend(@PathVariable long id, @PathVariable long invitationId, RedirectAttributes redirect) {
        attention.resendFriend(id, invitationId, ContactService.actor());
        redirect.addFlashAttribute("tab", "can-xu-ly");
        redirect.addFlashAttribute("flash", "Đã đưa khách về hàng chờ kết bạn. Hệ thống gửi lại một lần ở nhịp kế tiếp, theo hạn mức, khung giờ và khoảng nghỉ.");
        return "redirect:/campaigns/" + id + "?tab=can-xu-ly";
    }

    /** Tab "Cần xử lý tay": đối chiếu Tin 1 "không rõ" với lịch sử tin đã gửi trên Zalo (chỉ đọc, không gửi gì). */
    @PostMapping("/campaigns/{id}/attention/check-history")
    public String checkHistory(@PathVariable long id, RedirectAttributes redirect) {
        var r = historyCheck.checkCampaign(id, ContactService.actor());
        redirect.addFlashAttribute("tab", "can-xu-ly");
        redirect.addFlashAttribute("flash", !r.ok()
                ? "Chưa đối chiếu được lúc này (mã " + r.code() + "). Hệ thống sẽ tự thử lại; cầu nối chỉ đọc trong khung giờ và có trần mỗi giờ."
                : "Đã đối chiếu: " + r.sent() + " khách đã nhận Tin 1 (chuyển thành đã gửi), " + r.none() + " khách chưa thấy tin nào (có thể gửi lại một lần), "
                + r.unreadable() + " khách chưa đọc tới khoảng giờ đó (chưa kết luận).");
        return "redirect:/campaigns/" + id + "?tab=can-xu-ly";
    }

    /** Bật hoặc tắt việc tự xếp gửi lại Tin 1 cho khách đã đối chiếu mà chưa thấy tin nào (tắt mặc định). */
    @PostMapping("/campaigns/{id}/attention/auto-retry")
    public String autoRetry(@PathVariable long id, @RequestParam(defaultValue = "false") boolean on, RedirectAttributes redirect) {
        historyCheck.setAutoRetry(on, ContactService.actor());
        redirect.addFlashAttribute("tab", "can-xu-ly");
        redirect.addFlashAttribute("flash", on ? "Đã bật tự gửi lại Tin 1 một lần cho khách đã đối chiếu mà chưa thấy tin nào."
                : "Đã tắt tự gửi lại Tin 1.");
        return "redirect:/campaigns/" + id + "?tab=can-xu-ly";
    }

    /** Tab "Cần xử lý tay": xếp gửi lại Tin 1 MỘT lần cho khách "không rõ đã gửi chưa" (không gọi Zalo ngay). */
    @PostMapping("/campaigns/{id}/attention/{invitationId}/retry-invite")
    public String retryInvite(@PathVariable long id, @PathVariable long invitationId, RedirectAttributes redirect) {
        attention.retryInvite(id, invitationId, ContactService.actor());
        redirect.addFlashAttribute("tab", "can-xu-ly");
        redirect.addFlashAttribute("flash", "Đã xếp gửi lại Tin 1. Hệ thống gửi một lần ở nhịp kế tiếp, theo hạn mức, khung giờ và khoảng nghỉ.");
        return "redirect:/campaigns/" + id + "?tab=can-xu-ly";
    }

    /** Tab "Cần xử lý tay": xếp gửi lại Tin 1 cho mọi khách "không rõ" của chiến dịch, chỉ khi đã tick xác nhận. */
    @PostMapping("/campaigns/{id}/attention/retry-invites")
    public String retryAllInvites(@PathVariable long id, @RequestParam(required = false) String confirm, RedirectAttributes redirect) {
        if (confirm == null || confirm.isBlank()) {
            throw new vn.shop.crm.common.ImportException("Hãy tick ô xác nhận trước khi gửi lại hàng loạt.");
        }
        int n = attention.retryAllInvites(id, ContactService.actor());
        redirect.addFlashAttribute("tab", "can-xu-ly");
        redirect.addFlashAttribute("flash", n == 0 ? "Không có khách nào đủ điều kiện gửi lại Tin 1."
                : "Đã xếp gửi lại Tin 1 cho " + n + " khách. Hệ thống gửi từng khách ở các nhịp kế tiếp, theo hạn mức, khung giờ và khoảng nghỉ.");
        return "redirect:/campaigns/" + id + "?tab=can-xu-ly";
    }

    /** Tab "Cần xử lý tay": đánh dấu đã xử lý (ẩn khỏi tab, không đổi gì khác). */
    @PostMapping("/campaigns/{id}/attention/{invitationId}/done")
    public String attentionDone(@PathVariable long id, @PathVariable long invitationId, RedirectAttributes redirect) {
        attention.markDone(id, invitationId, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã đánh dấu đã xử lý.");
        return "redirect:/campaigns/" + id + "?tab=can-xu-ly";
    }

    /** Sửa nội dung tin nhờ khách kết bạn lại (gửi khi Zalo báo danh sách lời mời đầy). */
    @PostMapping("/campaigns/{id}/friend-ask-message")
    public String saveFriendAskMessage(@PathVariable long id, @RequestParam String template, RedirectAttributes redirect) {
        steps.saveFriendAskMessage(id, template, ContactService.actor());
        redirect.addFlashAttribute("tab", "tin");
        redirect.addFlashAttribute("flash", "Đã lưu nội dung tin nhờ khách kết bạn lại.");
        return "redirect:/campaigns/" + id;
    }

    private static java.time.LocalDate date(String v, String label) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalDate.parse(v.strip());
        } catch (java.time.format.DateTimeParseException e) {
            throw new ImportException(label + " không đúng (cần dạng năm-tháng-ngày).");
        }
    }

    private static java.time.LocalTime time(String v, String label) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return java.time.LocalTime.parse(v.strip());
        } catch (java.time.format.DateTimeParseException e) {
            throw new ImportException(label + " không đúng (cần dạng giờ:phút).");
        }
    }

    private static Integer number(String v, String label) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(v.strip());
        } catch (NumberFormatException e) {
            throw new ImportException(label + " phải là một số nguyên.");
        }
    }

    /** Ghi tay hai việc hệ thống không tự biết được: khách đã rời nhóm và khách từ chối (kể cả khi khách báo qua điện thoại). */
    /** Khách đã ra khỏi nhóm: số khách thật của nhóm giảm 1 (R8). */
    @PostMapping("/campaigns/{id}/invitations/{invitationId}/left")
    public String left(@PathVariable long id, @PathVariable long invitationId,
                       @RequestParam(required = false) String back, RedirectAttributes redirect) {
        invites.markLeft(invitationId);
        redirect.addFlashAttribute("flash", "Đã ghi: khách đã rời nhóm. Số khách thật của nhóm giảm 1 (nếu khách đó đã được tính).");
        return redirectTo(id, back);
    }

    private static String redirectTo(long campaignId, String back) {
        return "redirect:/campaigns/" + campaignId;
    }

    @PostMapping("/campaigns/{id}/invitations/{invitationId}/declined")
    public String declined(@PathVariable long id, @PathVariable long invitationId,
                           @RequestParam(required = false) String back, RedirectAttributes redirect) {
        invites.markDeclined(invitationId);
        redirect.addFlashAttribute("flash", "Đã ghi: khách từ chối. Số này vào danh sách từ chối vĩnh viễn, không nhắn lại. "
                + "Nếu khách đang ở trong nhóm, nhớ mời khách ra khỏi nhóm trên Zalo (số khách của nhóm đã giảm 1).");
        return redirectTo(id, back);
    }

    /** Duyệt chiến dịch cho hệ thống tự gửi Tin 1 qua bộ nối Zalo (D18). Chưa duyệt thì không tự gửi gì. */
    @PostMapping("/campaigns/{id}/auto-send/approve")
    public String approveAutoSend(@PathVariable long id, RedirectAttributes redirect) {
        autoSender.approveCampaign(id, ContactService.actor());
        redirect.addFlashAttribute("flash", messages.enabled()
                ? "Đã duyệt. Hệ thống sẽ tự gửi Tin 1 từng khách một theo hạn mức và khoảng nghỉ."
                : "Đã duyệt, nhưng công tắc \"Tự gửi tin\" ở trang Zalo tài khoản phụ đang TẮT nên chưa có tin nào được gửi.");
        return "redirect:/campaigns/" + id;
    }

    /** Bỏ duyệt: dừng tự gửi cho chiến dịch này ngay. */
    @PostMapping("/campaigns/{id}/auto-send/revoke")
    public String revokeAutoSend(@PathVariable long id, RedirectAttributes redirect) {
        autoSender.revokeCampaign(id, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã bỏ duyệt: hệ thống không tự gửi cho chiến dịch này nữa. Tin đã gửi giữ nguyên.");
        return "redirect:/campaigns/" + id;
    }

    /** Bật "tự nhận khách mới": khách mới đủ tiêu chí tự vào chiến dịch, không duyệt từng người. Tắt mặc định. */
    @PostMapping("/campaigns/{id}/auto-intake/enable")
    public String enableIntake(@PathVariable long id, RedirectAttributes redirect) {
        intake.enable(id, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã bật tự nhận khách mới: từ giờ khách mới nhập về, đủ tiêu chí, sẽ tự vào chiến dịch này và được gửi Tin 1 theo hạn mức.");
        return "redirect:/campaigns/" + id;
    }

    @PostMapping("/campaigns/{id}/auto-intake/disable")
    public String disableIntake(@PathVariable long id, RedirectAttributes redirect) {
        intake.disable(id, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã tắt tự nhận khách mới. Khách đã vào chiến dịch vẫn giữ nguyên.");
        return "redirect:/campaigns/" + id;
    }

    /** Lưu trữ chiến dịch cũ: bỏ duyệt tự gửi, tắt tự nhận khách mới, AI không còn coi là đang chạy, và luôn trả khách chưa nhắn về kho. */
    @PostMapping("/campaigns/{id}/archive")
    public String archiveCampaign(@PathVariable long id, RedirectAttributes redirect) {
        int n = archive.archive(id, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã lưu trữ chiến dịch: hệ thống không gửi Tin 1 mới cho chiến dịch này nữa và AI không còn coi nó là đang chạy. "
                + "Tin đã gửi và kết quả giữ nguyên."
                + (n > 0 ? " Đã trả " + n + " khách chưa nhắn về danh sách chưa được mời." : ""));
        return "redirect:/campaigns/" + id;
    }

    @PostMapping("/campaigns/{id}/restore")
    public String restoreCampaign(@PathVariable long id, RedirectAttributes redirect) {
        archive.restore(id, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã khôi phục chiến dịch. Chiến dịch chưa được duyệt tự gửi: bạn duyệt lại ở tab \"Tổng quan và lời mời\" nếu muốn gửi tiếp.");
        return "redirect:/campaigns/" + id;
    }

    @PostMapping("/campaigns/{id}/cancel-unsent")
    public String cancelUnsent(@PathVariable long id, RedirectAttributes redirect) {
        int n = invites.cancelUnsent(id);
        redirect.addFlashAttribute("flash", "Đã hủy " + n + " lời mời chưa gửi. Các khách này quay về danh sách "
                + "chưa được mời.");
        return "redirect:/campaigns/" + id;
    }

    @PostMapping("/campaigns/pause-all")
    public String pauseAll(@RequestParam(required = false) String reason, RedirectAttributes redirect) {
        settings.pauseAll(reason == null || reason.isBlank() ? "Tạm dừng thủ công" : reason.strip(),
                ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã tạm dừng TẤT CẢ chiến dịch.");
        return "redirect:/campaigns";
    }

    @PostMapping("/campaigns/resume-all")
    public String resumeAll(RedirectAttributes redirect) {
        settings.resumeAll(ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã bỏ tạm dừng.");
        return "redirect:/campaigns";
    }
}
