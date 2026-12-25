package vn.shop.crm.zalo;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;
import vn.shop.crm.bot.HandoffService;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.inbox.ComebackService;
import vn.shop.crm.inbox.InboxBoard;
import vn.shop.crm.inbox.RefusalReviewService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Trang "Tin nhắn khách": cuộc trò chuyện giữa tài khoản Zalo phụ và khách, cùng việc cần người thật xử lý của khách đó, trên MỘT trang
 * (chủ dự án 16/12/2026 gộp trang "Việc cần người thật xử lý" vào "Lịch sử tin nhắn"). Ba thẻ:
 * <ul>
 *   <li>{@code viec}: các khách đang có việc, gấp trước. Mở một khách thì thấy các việc và nút xử lý ngay trên cuộc trò chuyện.</li>
 *   <li>{@code tat-ca}: mọi cuộc trò chuyện của một tài khoản, mặc định chỉ khách đã nhắn tới, {@code moi=true} là mọi cuộc (như Hộp thư).</li>
 *   <li>{@code nhom}: việc từ nhóm Zalo và các việc máy đã tự làm 14 ngày qua (có nút Hoàn tác).</li>
 * </ul>
 * Trang này vẫn KHÔNG gửi tin, không gọi Zalo (chủ dự án 01/12/2026: "chỉ cần xem lịch sử nhắn tin thôi"). Nút xử lý việc gửi về đúng các đường POST cũ
 * ở {@code /handoffs/...} (BotController), kèm {@code back} để quay lại đúng khách đang xem. Chỉ chủ vào được ({@code /zalo/**}).
 */
@Controller
@RequestMapping("/zalo/chat")
public class ZaloChatController {

    static final String TAB_WORK = "viec";
    static final String TAB_ALL = "tat-ca";
    static final String TAB_GROUP = "nhom";

    private final ZaloChatView view;
    private final ZaloAccountRegistry accounts;
    private final InboxBoard inbox;
    private final HandoffService handoffs;
    private final RefusalReviewService refusals;
    private final ComebackService comebacks;
    private final AppSettings settings;
    private final HandoffAlert handoffAlert;

    public ZaloChatController(ZaloChatView view, ZaloAccountRegistry accounts, InboxBoard inbox, HandoffService handoffs,
                              RefusalReviewService refusals, ComebackService comebacks, AppSettings settings, HandoffAlert handoffAlert) {
        this.view = view;
        this.accounts = accounts;
        this.inbox = inbox;
        this.handoffs = handoffs;
        this.refusals = refusals;
        this.comebacks = comebacks;
        this.settings = settings;
        this.handoffAlert = handoffAlert;
    }

    @GetMapping
    public String page(@RequestParam(required = false) Long customer, @RequestParam(required = false) String tab,
                       @RequestParam(defaultValue = "false") boolean done, @RequestParam(defaultValue = "false") boolean moi, Model model) {
        long account = ZaloAccountContext.current();
        InboxBoard.Board board = inbox.load();
        List<InboxBoard.Waiting> waiting = inbox.waiting(board);
        Set<Long> waitingIds = waiting.stream().map(InboxBoard.Waiting::customerId).collect(Collectors.toSet());
        String current = pickTab(tab, customer, waitingIds);

        // Mở đúng tài khoản của việc; việc không ghi tài khoản thì lấy tài khoản có tin gần nhất với khách.
        Map<Long, Long> latest = view.latestAccounts(waiting.stream().filter(w -> w.accountId() == null).map(InboxBoard.Waiting::customerId).toList());
        Map<Long, Long> accountOf = new LinkedHashMap<>();
        for (InboxBoard.Waiting w : waiting) {
            long a = w.accountId() != null ? w.accountId() : latest.getOrDefault(w.customerId(), account);
            // Tài khoản đã tắt hoặc gỡ cấu hình thì không mở được (?account= lạ bị chặn): mở bằng tài khoản đang xem, vẫn thấy việc.
            accountOf.put(w.customerId(), accounts.selectable(a) ? a : account);
        }
        List<ZaloAccountRegistry.View> accountViews = accounts.views();
        Map<Long, String> accountLabels = accountViews.stream()
                .collect(Collectors.toMap(ZaloAccountRegistry.View::id, ZaloAccountRegistry.View::label, (a, b) -> a, LinkedHashMap::new));

        model.addAttribute("tab", current);
        model.addAttribute("account", account); // tab chọn tài khoản và mọi link giữ đúng ?account=
        model.addAttribute("moi", moi ? true : null); // null thì link không mang ?moi=
        model.addAttribute("accounts", accountViews);
        model.addAttribute("accountLabels", accountLabels);
        model.addAttribute("keepDays", ZaloMessageJournal.KEEP_DAYS);
        model.addAttribute("waiting", waiting);
        model.addAttribute("waitingIds", waitingIds);
        model.addAttribute("accountOf", accountOf);
        model.addAttribute("safetyCount", board.safety().size());
        model.addAttribute("botEnabled", settings.botEnabled());
        model.addAttribute("handoffAlertOn", handoffAlert.on());

        List<HandoffService.Row> groupRows = handoffs.list(false);
        long groupDone = groupRows.stream().filter(r -> "RESOLVED".equals(r.status())).count();
        model.addAttribute("groupOpen", groupRows.size() - groupDone);

        if (TAB_GROUP.equals(current)) {
            model.addAttribute("rows", groupRows.stream().filter(r -> done == "RESOLVED".equals(r.status())).toList());
            model.addAttribute("done", done);
            model.addAttribute("doneCount", groupDone);
            model.addAttribute("autoRefusals", refusals.recentAuto(14));
            model.addAttribute("comebackLifted", comebacks.recentLifted(14));
            model.addAttribute("back", "/zalo/chat?tab=" + TAB_GROUP);
            return "zalo-chat";
        }

        if (TAB_ALL.equals(current)) {
            model.addAttribute("threads", view.threads(account, !moi));
        }
        if (customer != null) {
            InboxBoard.Board tasks = board.forCustomer(customer);
            var history = view.customerName(account, customer);
            var name = history.or(() -> tasks.isEmpty() ? java.util.Optional.<String>empty() : view.anyCustomerName(customer));
            name.ifPresent(n -> {
                model.addAttribute("selectedId", customer);
                model.addAttribute("selectedName", n);
                model.addAttribute("tasks", tasks);
                model.addAttribute("days", history.isPresent() ? view.days(account, customer) : List.of());
                model.addAttribute("back", UriComponentsBuilder.fromPath("/zalo/chat").queryParam("tab", current)
                        .queryParam("customer", customer).queryParam("account", account)
                        .queryParamIfPresent("moi", moi ? java.util.Optional.of(true) : java.util.Optional.empty()).build().toUriString());
            });
        }
        return "zalo-chat";
    }

    /** Thẻ đang mở: theo {@code ?tab=} nếu hợp lệ; không có thì mở "Cần xử lý" khi còn việc (hoặc khách đang xem có việc), còn lại "Tất cả". */
    static String pickTab(String tab, Long customer, Set<Long> waitingIds) {
        if (TAB_WORK.equals(tab) || TAB_ALL.equals(tab) || TAB_GROUP.equals(tab)) {
            return tab;
        }
        if (customer != null) {
            return waitingIds.contains(customer) ? TAB_WORK : TAB_ALL;
        }
        return waitingIds.isEmpty() ? TAB_ALL : TAB_WORK;
    }
}
