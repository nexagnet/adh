package vn.shop.crm.zalo;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.common.ImportException;

import java.security.Principal;
import java.time.LocalDateTime;
import java.util.Base64;

/**
 * Trang quản trị "Zalo tài khoản phụ" (D16): mức, hạn mức, dừng/mở lại, quét QR, hàng chờ duyệt, hàng đợi tay, nhật ký.
 * Chỉ admin (cấu hình bảo mật chặn {@code /zalo/**} cho vai trò OWNER). Ảnh QR chỉ nằm trong phản hồi của
 * {@code /zalo/login}, không lưu đĩa, không ghi log, không cache. Mật khẩu, mã OTP Zalo không đi qua trang này.
 */
@Controller
@RequestMapping("/zalo")
public class ZaloAutoController {

    private final ZaloAutoService service;
    private final ZaloMessageService messages;
    private final vn.shop.crm.send.SendService send;
    private final ZaloGroupCreationService groupMaker;
    private final ZaloDeputyService deputy;
    private final ZaloDeputyReconcileService deputyReconcile;

    private final ZaloInboxService inbox;
    private final vn.shop.crm.inbox.ComebackService comebacks;

    private final ZaloHealthService health;

    private final ZaloQueueView queueView;

    private final ZaloAccountRegistry accounts;

    private final ZaloDrift drift;

    public ZaloAutoController(ZaloAutoService service, ZaloMessageService messages, vn.shop.crm.send.SendService send,
                              ZaloGroupCreationService groupMaker, ZaloDeputyService deputy,
                              ZaloDeputyReconcileService deputyReconcile, ZaloInboxService inbox,
                              vn.shop.crm.inbox.ComebackService comebacks, ZaloHealthService health, ZaloQueueView queueView,
                              ZaloAccountRegistry accounts, ZaloDrift drift) {
        this.drift = drift;
        this.accounts = accounts;
        this.queueView = queueView;
        this.health = health;
        this.inbox = inbox;
        this.comebacks = comebacks;
        this.groupMaker = groupMaker;
        this.deputy = deputy;
        this.deputyReconcile = deputyReconcile;
        this.service = service;
        this.messages = messages;
        this.send = send;
    }

    private void requireEnabled() {
        if (!service.settings().props().enabled()) {
            throw new ImportException("Bộ nối Zalo chưa được bật ở cấu hình triển khai (APP_ZALO_AUTO_ENABLED), nên chưa dùng được.");
        }
    }

    private static String by(Principal p) {
        return p == null ? "system" : p.getName();
    }

    /** Các tab của trang Zalo (chọn bằng {@code ?tab=}, không script); tab lạ thì về "Tình trạng". */
    public record Tab(String key, String label) {
    }

    static final java.util.List<Tab> TABS = java.util.List.of(
            new Tab("tinh-trang", "Tình trạng"), new Tab("cau-hinh", "Tài khoản"),
            new Tab("gioi-han", "Giới hạn"), new Tab("nhom", "Nhóm"),
            new Tab("lech", "Lệch trạng thái"), new Tab("thu", "Thử và nhật ký"));

    @GetMapping
    public String page(@RequestParam(defaultValue = "tinh-trang") String tab, Model model, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        model.addAttribute("tabs", TABS);
        // D23: nhiều tài khoản phụ: chọn tài khoản để xem và chỉnh (bộ chặn yêu cầu đã gắn tài khoản đang chọn cho cả trang này)
        var accountViews = accounts.views();
        model.addAttribute("accounts", accountViews);
        model.addAttribute("multi", accountViews.size() > 1);
        model.addAttribute("account", ZaloAccountContext.current());
        var current = accountViews.stream().filter(v -> v.id() == ZaloAccountContext.current()).findFirst();
        model.addAttribute("accountLabel", current.map(ZaloAccountRegistry.View::label).orElse("Tài khoản phụ 1"));
        model.addAttribute("accountEnabled", current.map(ZaloAccountRegistry.View::enabled).orElse(true));
        model.addAttribute("multiRunning", accounts.multiEnabled());
        model.addAttribute("totalDaily", messages.totalDaily());
        model.addAttribute("totalMax", ZaloMessageService.TOTAL_HARD_CAP);
        model.addAttribute("totalUsed", messages.usedTodayAllAccounts());
        String activeTab = TABS.stream().anyMatch(t -> t.key().equals(tab)) ? tab : "tinh-trang";
        model.addAttribute("tab", activeTab);
        model.addAttribute("driftCount", drift.count());
        if ("lech".equals(activeTab)) {
            model.addAttribute("driftRows", drift.rows());
        }
        ZaloAutoSettings cfg = service.settings();
        boolean enabled = cfg.props().enabled();
        model.addAttribute("enabled", enabled);
        model.addAttribute("modes", ZaloMode.values());
        model.addAttribute("chosen", cfg.chosenMode());
        model.addAttribute("effective", cfg.effectiveMode());
        model.addAttribute("tripped", cfg.tripped());
        model.addAttribute("trippedReason", cfg.trippedReason());
        model.addAttribute("sharedHaltSource", cfg.sharedHaltSource());
        // Tài khoản đang giữ lệnh dừng (mở lại phải bấm ở đó): chính tài khoản đang xem, hoặc tài khoản khác đã báo lỗi
        Long haltAccount = cfg.sharedHaltSource() == null ? (Long) ZaloAccountContext.current() : cfg.sharedHaltSource();
        model.addAttribute("haltAccount", haltAccount);
        model.addAttribute("haltAccountLabel", accountViews.stream().filter(v -> v.id() == haltAccount)
                .findFirst().map(ZaloAccountRegistry.View::label).orElse("Tài khoản phụ " + haltAccount));
        model.addAttribute("trippedAt", cfg.trippedAt() == null ? null
                : LocalDateTime.ofInstant(cfg.trippedAt(), cfg.clock().getZone()));
        model.addAttribute("props", cfg.props());
        // Giới hạn gửi tay, tạm dừng, nhật ký chiến dịch (trước là trang /sending): hiện cả khi bộ nối tắt.
        model.addAttribute("send", send.status());
        if (enabled) {
            ZaloGateway.Status st = service.bridgeStatus();
            model.addAttribute("bridge", st);
            model.addAttribute("quota", cfg.quota());
            model.addAttribute("msg", messages.quota());
            model.addAttribute("queue", queueView.preview());
            model.addAttribute("friendDaily", messages.friendDaily());
            model.addAttribute("friendUsed", messages.friendUsedToday());
            model.addAttribute("friendMax", cfg.props().friendMaxDaily());
            model.addAttribute("friendWithdrawDays", messages.friendWithdrawDays());
            model.addAttribute("friendPending", messages.friendPending());
            model.addAttribute("undoUsed", messages.undoUsedToday());
            model.addAttribute("undoMax", cfg.props().friendUndoDaily());
            model.addAttribute("friendPausedUntil", messages.friendPausedUntil()
                    .map(t -> LocalDateTime.ofInstant(t, cfg.clock().getZone())).orElse(null));
            model.addAttribute("waiting", service.waiting());
            model.addAttribute("manual", service.manualQueue());
            model.addAttribute("candidates", service.candidates());
            model.addAttribute("log", cfg.recentLog(40));
            model.addAttribute("healthOpen", health.open());
            model.addAttribute("healthRecent", health.recent(15));
            ZaloGroupSettings gs = groupMaker.settings();
            model.addAttribute("groupModes", ZaloGroupMode.values());
            model.addAttribute("groupChosen", gs.chosenMode());
            model.addAttribute("groupMin", gs.minCustomers());
            model.addAttribute("groupTarget", gs.targetCustomers());
            model.addAttribute("longWaiting", service.longWaitingCount(gs.alertDays()));
            model.addAttribute("longWaitingDays", gs.alertDays());
            model.addAttribute("groupSoftCap", groupMaker.softCap());
            model.addAttribute("groupMergeDays", gs.mergeUpDays());
            model.addAttribute("groupRelaxDays", gs.relaxDays());
            model.addAttribute("groupAlertDays", gs.alertDays());
            model.addAttribute("groupProps", gs.props());
            model.addAttribute("welcomeOn", gs.welcomeEnabled());
            model.addAttribute("welcomeTemplate", gs.welcomeTemplate());
            model.addAttribute("offerPhrase", gs.offerPhrase());
            model.addAttribute("welcomeLink", gs.shopLink());
            model.addAttribute("welcomeMax", ZaloGroupSettings.MAX_WELCOME);
            if ("nhom".equals(activeTab) || "cau-hinh".equals(activeTab) || "tinh-trang".equals(activeTab)) {
                model.addAttribute("deputyCurrent", deputy.current());
                model.addAttribute("deputyReconcileEnabled", deputyReconcile.enabled());
                model.addAttribute("deputyConfigBlocker", deputyReconcile.configurationBlocker());
            }
            if ("nhom".equals(activeTab)) {
                model.addAttribute("deputyReconcileManaged", deputyReconcile.managesBackfill());
                model.addAttribute("deputyCandidate", deputy.candidate().orElse(null));
                model.addAttribute("deputyGroups", deputyReconcile.groupStatuses());
                model.addAttribute("deputyTimeZone", cfg.clock().getZone().getId());
            }
            model.addAttribute("inboxRunning", inbox.running());
            model.addAttribute("groupMayNow", groupMaker.mayCreateNow());
            model.addAttribute("proposals", groupMaker.recent(10));
        }
        return "zalo";
    }

    @PostMapping("/mode")
    public String mode(@RequestParam ZaloMode mode, @RequestParam(defaultValue = "false") boolean confirmedTested,
                       Principal user, RedirectAttributes redirect) {
        requireEnabled();
        service.settings().setMode(mode, confirmedTested, by(user));
        redirect.addFlashAttribute("flash", "Đã chuyển sang mức: " + mode.label() + ".");
        return "redirect:/zalo?tab=nhom";
    }

    // ---------- khách từng từ chối nhắn lại muốn mua (D19) ----------

    @PostMapping("/comeback-mode")
    public String comebackMode(@RequestParam vn.shop.crm.inbox.ComebackService.Mode mode,
                               @RequestParam(defaultValue = "false") boolean confirmedTested, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        comebacks.setMode(mode, confirmedTested, by(user));
        redirect.addFlashAttribute("flash", "Đã chuyển việc khách quay lại sang mức: " + mode.label() + ".");
        return "redirect:/zalo/reply?tab=bat-tat#tin-rieng";
    }

    // ---------- tự tạo nhóm theo khu vực (D19) ----------

    @PostMapping("/group-mode")
    public String groupMode(@RequestParam ZaloGroupMode mode, @RequestParam(defaultValue = "false") boolean confirmedTested,
                            Principal user, RedirectAttributes redirect) {
        requireEnabled();
        groupMaker.settings().setMode(mode, confirmedTested, by(user));
        redirect.addFlashAttribute("flash", "Đã chuyển việc tự tạo nhóm sang mức: " + mode.label() + ".");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    @PostMapping("/group-limits")
    public String groupLimits(@RequestParam int minCustomers, @RequestParam(required = false) Integer targetCustomers,
                              @RequestParam(required = false) Integer softCap, @RequestParam(required = false) Integer mergeUpDays,
                              @RequestParam(required = false) Integer relaxDays, @RequestParam(required = false) Integer alertDays,
                              Principal user, RedirectAttributes redirect) {
        requireEnabled();
        ZaloGroupSettings gs = groupMaker.settings();
        int target = targetCustomers == null ? gs.targetCustomers() : targetCustomers;
        int cap = softCap == null ? groupMaker.softCap() : softCap;
        if (cap < target) {
            throw new vn.shop.crm.common.ImportException("Trần mềm không được thấp hơn mục tiêu số khách mỗi nhóm.");
        }
        gs.setLimits(minCustomers, target, by(user));
        groupMaker.setSoftCap(cap, by(user));
        gs.setDays(mergeUpDays == null ? gs.mergeUpDays() : mergeUpDays, relaxDays == null ? gs.relaxDays() : relaxDays,
                alertDays == null ? gs.alertDays() : alertDays, by(user));
        redirect.addFlashAttribute("flash", "Đã lưu ngưỡng và sức chứa nhóm.");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    @PostMapping("/group-welcome")
    public String groupWelcome(@RequestParam(defaultValue = "false") boolean enabled, @RequestParam(defaultValue = "") String template,
                               @RequestParam(defaultValue = "") String shopLink, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        groupMaker.settings().setWelcome(enabled, template, shopLink, by(user));
        redirect.addFlashAttribute("flash", "Đã lưu tin chào đầu nhóm.");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    // ---------- mẹ làm phó nhóm: nhập số điện thoại, xem tên và ảnh, xác nhận ----------

    @PostMapping("/deputy/lookup")
    public String deputyLookup(@RequestParam String phone, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        ZaloDeputyService.LookupOutcome r = deputy.lookup(phone, by(user));
        redirect.addFlashAttribute("deputyMsg", r.message());
        redirect.addFlashAttribute("deputyStatus", r.status().name());
        return "redirect:/zalo?tab=nhom#pho-nhom";
    }

    @PostMapping("/deputy/confirm")
    public String deputyConfirm(@RequestParam String revision, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        deputy.confirm(revision, by(user));
        redirect.addFlashAttribute("deputyMsg", "Đã lưu người được bổ nhiệm cho tài khoản này. Xem trạng thái từng nhóm bên dưới.");
        redirect.addFlashAttribute("deputyStatus", "FOUND");
        return "redirect:/zalo?tab=nhom#pho-nhom";
    }

    @PostMapping("/deputy/cancel")
    public String deputyCancel(Principal user, RedirectAttributes redirect) {
        requireEnabled();
        deputy.cancelCandidate(by(user));
        redirect.addFlashAttribute("deputyMsg", "Đã bỏ kết quả vừa tra. Nhập lại số điện thoại nếu cần.");
        return "redirect:/zalo?tab=nhom#pho-nhom";
    }

    @PostMapping("/deputy/clear")
    public String deputyClear(Principal user, RedirectAttributes redirect) {
        requireEnabled();
        deputy.clear(by(user));
        redirect.addFlashAttribute("deputyMsg", "Đã bỏ người được bổ nhiệm đã lưu. Quyền đã cấp trên Zalo vẫn được giữ.");
        return "redirect:/zalo?tab=nhom#pho-nhom";
    }

    @PostMapping("/deputy/reconcile/switch")
    public String switchDeputyReconciliation(@RequestParam boolean on, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        deputyReconcile.setEnabled(on, by(user));
        redirect.addFlashAttribute("deputyMsg", on
                ? "Đã bật tự đối chiếu phó nhóm cho tài khoản này."
                : "Đã tắt tự đối chiếu phó nhóm cho tài khoản này.");
        return "redirect:/zalo?tab=nhom#pho-nhom";
    }

    @PostMapping("/group-proposals/{id}/approve")
    public String approveProposal(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        groupMaker.approve(id, by(user));
        redirect.addFlashAttribute("flash", "Đã duyệt. Nhóm được tạo ở nhịp kế tiếp nếu đang trong giờ và còn trần mỗi ngày.");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    @PostMapping("/group-proposals/{id}/reject")
    public String rejectProposal(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        groupMaker.reject(id, by(user));
        redirect.addFlashAttribute("flash", "Đã từ chối đề xuất. Khu vực này không được đề xuất lại trong 24 giờ.");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    @PostMapping("/group-proposals/{id}/checked")
    public String checkedProposal(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        groupMaker.acknowledge(id, by(user));
        redirect.addFlashAttribute("flash", "Đã ghi nhận bạn kiểm tra trên Zalo. Bộ nối vẫn dừng cho tới khi bấm Mở lại.");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    @PostMapping("/group-proposals/{id}/deputy-retry")
    public String retryDeputy(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        ZaloGroupMaker.DeputyResult r = groupMaker.retryDeputy(id, by(user));
        redirect.addFlashAttribute("flash", r.ok()
                ? "Đã đặt mẹ làm phó nhóm."
                : r.outcome() == ZaloGroupMaker.GroupOutcome.UNREACHABLE || r.outcome() == ZaloGroupMaker.GroupOutcome.RATE_LIMITED
                        || "WINDOW".equals(r.code()) || "NOT_ACTIVE".equals(r.code()) || "BUSY".equals(r.code())
                ? "Chưa gọi được Zalo lúc này (mã: " + (r.code() == null ? "không rõ" : r.code()) + "). Lần thử này không bị tính, hệ thống không dừng. Thử lại sau."
                : "Chưa đặt được mẹ làm phó nhóm (mã lỗi: " + (r.code() == null ? "không rõ" : r.code()) + "). Mã này đã ghi vào nhật ký. Có thể thử lại hoặc thêm tay trong Zalo.");
        return "redirect:/zalo?tab=nhom#tao-nhom";
    }

    @PostMapping("/limits")
    public String limits(@RequestParam int daily, @RequestParam int hourly, @RequestParam int gap, Principal user,
                         RedirectAttributes redirect) {
        requireEnabled();
        service.settings().setLimits(daily, hourly, gap, by(user));
        redirect.addFlashAttribute("flash", "Đã lưu hạn mức.");
        return "redirect:/zalo?tab=gioi-han";
    }

    /** Công tắc tự gửi tin cho khách (D18). Mặc định TẮT; bật/tắt ghi vào nhật ký. */
    @PostMapping("/messages/switch")
    public String messageSwitch(@RequestParam boolean on, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        messages.setEnabled(on, by(user));
        redirect.addFlashAttribute("flash", on
                ? "Đã BẬT tự gửi tin. Chỉ chiến dịch đã được duyệt mới được gửi, theo hạn mức và khoảng nghỉ dưới đây."
                : "Đã TẮT tự gửi tin. Không có tin nào được gửi nữa.");
        return "redirect:/zalo?tab=tinh-trang";
    }

    @PostMapping("/messages/limits")
    public String messageLimits(@RequestParam int daily, @RequestParam int gap, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        messages.setLimits(daily, gap, by(user));
        redirect.addFlashAttribute("flash", "Đã lưu hạn mức tin.");
        return "redirect:/zalo?tab=gioi-han";
    }

    /** Trần TỔNG số khách được nhắn mỗi ngày của mọi tài khoản cộng lại (D23). */
    @PostMapping("/messages/total-limit")
    public String totalLimit(@RequestParam int daily, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        messages.setTotalDaily(daily, by(user));
        redirect.addFlashAttribute("flash", "Đã lưu trần tổng số khách mỗi ngày của mọi tài khoản.");
        return "redirect:/zalo?tab=gioi-han";
    }

    /** Tạm ngưng hoặc bật lại một tài khoản thêm. Khách đã gắn tài khoản đó ở yên, không chuyển sang tài khoản khác. */
    @PostMapping("/accounts/{id}/enabled")
    public String accountEnabled(@PathVariable long id, @RequestParam boolean on,
                                 @RequestParam(defaultValue = "tinh-trang") String tab, RedirectAttributes redirect) {
        accounts.setEnabled(id, on);
        redirect.addAttribute("account", id);
        redirect.addFlashAttribute("flash", on ? "Đã bật tài khoản " + id + "." : "Đã tạm ngưng tài khoản " + id + ": không gửi, không đọc tin.");
        return "cau-hinh".equals(tab) ? "redirect:/zalo?tab=cau-hinh" : "redirect:/zalo?tab=tinh-trang";
    }

    @PostMapping("/messages/friend-limit")
    public String friendLimit(@RequestParam int daily, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        messages.setFriendDaily(daily, by(user));
        redirect.addFlashAttribute("flash", daily == 0 ? "Đã TẮT lời mời kết bạn tự động." : "Đã lưu hạn mức lời mời kết bạn.");
        return "redirect:/zalo?tab=gioi-han";
    }

    /** Bỏ tạm dừng lời mời kết bạn (sau Z223) mà không đổi bộ đếm. */
    @PostMapping("/messages/friend-resume")
    public String friendResume(Principal user, RedirectAttributes redirect) {
        requireEnabled();
        messages.resumeFriendRequests(by(user));
        redirect.addFlashAttribute("flash", "Đã mở lại việc gửi lời mời kết bạn.");
        return "redirect:/zalo?tab=gioi-han";
    }

    @PostMapping("/messages/friend-withdraw")
    public String friendWithdraw(@RequestParam int days, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        messages.setFriendWithdrawDays(days, by(user));
        redirect.addFlashAttribute("flash", days == 0 ? "Đã TẮT việc tự thu hồi lời mời kết bạn."
                : "Đã lưu: lời mời kết bạn quá " + days + " ngày chưa ai đồng ý sẽ được tự thu hồi.");
        return "redirect:/zalo?tab=gioi-han";
    }

    @PostMapping("/stop")
    public String stop(Principal user, RedirectAttributes redirect) {
        requireEnabled();
        boolean ok = service.stopNow(by(user));
        redirect.addFlashAttribute("flash", ok
                ? "Đã dừng bộ nối Zalo. Không có gì được thêm cho tới khi bấm Mở lại."
                : "Adh đã chặn mọi việc thêm người, nhưng chưa báo được cho dịch vụ cầu nối (không gọi được). Hãy kiểm tra dịch vụ zalo-bridge.");
        return "redirect:/zalo?tab=tinh-trang";
    }

    @PostMapping("/reopen")
    public String reopen(@RequestParam(defaultValue = "false") boolean checked, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        boolean ok = service.reopen(by(user), checked);
        redirect.addFlashAttribute("flash", ok ? "Đã mở lại, bộ nối đang nghe bằng phiên đã lưu."
                : "Chưa mở lại được: cầu nối chưa nghe được (có thể cần quét lại mã QR hoặc không gọi được cầu nối). Vẫn đang dừng.");
        return "redirect:/zalo?tab=tinh-trang";
    }

    @PostMapping("/logout")
    public String logout(Principal user, RedirectAttributes redirect) {
        requireEnabled();
        boolean ok = service.logout(by(user));
        redirect.addFlashAttribute("flash", ok
                ? "Đã đăng xuất tài khoản phụ khỏi bộ nối. Muốn dùng lại hãy quét mã QR."
                : "Adh đã dừng bộ nối nhưng chưa xóa được phiên ở dịch vụ cầu nối (không gọi được). Hãy kiểm tra dịch vụ zalo-bridge.");
        return "redirect:/zalo?tab=tinh-trang";
    }

    // ---------- quét QR ----------

    @PostMapping("/login/start")
    public String loginStart(@RequestParam(required = false) String tab, Principal user) {
        requireEnabled();
        service.startLogin(by(user));
        return "cau-hinh".equals(tab) ? "redirect:/zalo/login?tab=cau-hinh" : "redirect:/zalo/login";
    }

    @GetMapping("/login")
    public String login(@RequestParam(required = false) String tab, Principal user, Model model, HttpServletResponse response,
                        RedirectAttributes redirect) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        requireEnabled();
        boolean returnToConfig = "cau-hinh".equals(tab);
        ZaloSession.Login l = service.loginStatus(by(user));
        if (l.state() == ZaloSession.LoginState.DONE) {
            redirect.addFlashAttribute("flash", "Đăng nhập tài khoản phụ xong.");
            return returnToConfig ? "redirect:/zalo?tab=cau-hinh" : "redirect:/zalo";
        }
        model.addAttribute("returnToConfig", returnToConfig);
        model.addAttribute("state", l.state().name());
        model.addAttribute("scannedId", l.scannedId());
        model.addAttribute("waiting", l.state() == ZaloSession.LoginState.WAITING_SCAN
                || l.state() == ZaloSession.LoginState.SCANNED);
        model.addAttribute("qr", l.qrPng() == null ? null
                : "data:image/png;base64," + Base64.getEncoder().encodeToString(l.qrPng()));
        return "zalo-login";
    }

    // ---------- nhóm Zalo của tài khoản phụ: chọn mã nhóm ----------

    @GetMapping("/groups")
    public String zaloGroups(Model model, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        requireEnabled();
        ZaloSession.GroupList list = service.zaloGroups();
        var adh = service.adhGroups();
        java.util.Map<String, String> assigned = new java.util.HashMap<>();
        for (var g : adh) {
            if (g.hasZaloId()) {
                assigned.put(g.zaloGroupId(), g.name());
            }
        }
        model.addAttribute("ok", list.ok());
        model.addAttribute("failCode", list.code());
        model.addAttribute("zaloGroups", list.groups());
        model.addAttribute("adhGroups", adh);
        model.addAttribute("assigned", assigned);
        return "zalo-groups";
    }

    @PostMapping("/groups/assign")
    public String assign(@RequestParam long adhGroupId, @RequestParam String zaloGroupId, RedirectAttributes redirect) {
        requireEnabled();
        service.assignZaloGroup(adhGroupId, zaloGroupId);
        redirect.addFlashAttribute("flash", "Đã gán mã nhóm Zalo cho nhóm của Adh. Bộ nối chỉ thêm khách vào nhóm có mã.");
        return "redirect:/zalo/groups";
    }

    // ---------- duyệt và hàng đợi tay ----------

    @PostMapping("/invitations/{id}/approve")
    public String approve(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        service.approve(id, by(user));
        redirect.addFlashAttribute("flash", "Đã duyệt. Bộ nối sẽ thêm khách vào nhóm khi tới lượt trong hạn mức.");
        return "redirect:/zalo?tab=nhom";
    }

    @PostMapping("/invitations/{id}/retry")
    public String retry(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        service.retry(id, by(user));
        redirect.addFlashAttribute("flash", "Đã đưa về chờ duyệt, hãy duyệt lại nếu muốn thử một lần nữa.");
        return "redirect:/zalo?tab=nhom";
    }

    @PostMapping("/invitations/{id}/release")
    public String release(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        service.release(id, by(user));
        redirect.addFlashAttribute("flash", "Đã bỏ khỏi hàng chờ của bộ nối. Mẹ thêm khách này tay trên Zalo.");
        return "redirect:/zalo?tab=nhom";
    }

    @PostMapping("/drift/{id}/resend")
    public String driftResend(@PathVariable long id, Principal user, RedirectAttributes redirect) {
        drift.resend(id, by(user));
        redirect.addFlashAttribute("flash", "Đã xếp lời mời kết bạn vào hàng chờ gửi lại. ADH gửi theo giờ, hạn mức và khoảng nghỉ như thường.");
        return "redirect:/zalo?tab=lech";
    }

    @PostMapping("/drift/{id}/ack")
    public String driftAck(@PathVariable long id, @RequestParam String kind, Principal user, RedirectAttributes redirect) {
        drift.acknowledge(id, kind, by(user));
        redirect.addFlashAttribute("flash", "Đã ghi nhận là đã xem.");
        return "redirect:/zalo?tab=lech";
    }

    @PostMapping("/manual/{eventId}/resolve")
    public String resolve(@PathVariable long eventId, @RequestParam long invitationId, Principal user,
                          RedirectAttributes redirect) {
        requireEnabled();
        service.resolve(eventId, invitationId, by(user));
        redirect.addFlashAttribute("flash", "Đã ghép. Khách này đi tiếp theo mức hiện tại.");
        return "redirect:/zalo?tab=nhom";
    }

    @PostMapping("/manual/{eventId}/dismiss")
    public String dismiss(@PathVariable long eventId, Principal user, RedirectAttributes redirect) {
        requireEnabled();
        service.dismiss(eventId, by(user));
        redirect.addFlashAttribute("flash", "Đã bỏ qua dòng này.");
        return "redirect:/zalo?tab=nhom";
    }
}
