package vn.shop.crm.zalo;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Trang "Lịch sử tin nhắn": xem lại cuộc trò chuyện giữa tài khoản Zalo phụ và khách, giống khung chat Zalo. CHỈ XEM (chủ dự án 01/12/2026: "chỉ cần xem
 * lịch sử nhắn tin thôi, không cần làm thao tác gì khác"): chỉ có đường GET, không có ô soạn, không nút gửi, không gọi Zalo. Chỉ chủ vào được
 * ({@code /zalo/**}). Tài khoản xem lấy từ {@code ?account=} như các trang Zalo khác.
 */
@Controller
@RequestMapping("/zalo/chat")
public class ZaloChatController {

    private final ZaloChatView view;
    private final ZaloAccountRegistry accounts;

    public ZaloChatController(ZaloChatView view, ZaloAccountRegistry accounts) {
        this.view = view;
        this.accounts = accounts;
    }

    @GetMapping
    public String page(@RequestParam(required = false) Long customer, Model model) {
        long account = ZaloAccountContext.current();
        model.addAttribute("account", account); // tab chọn tài khoản và mọi link giữ đúng ?account=
        model.addAttribute("accounts", accounts.views());
        model.addAttribute("threads", view.threads(account));
        model.addAttribute("keepDays", ZaloMessageJournal.KEEP_DAYS);
        if (customer != null) {
            view.customerName(account, customer).ifPresent(name -> {
                model.addAttribute("selectedId", customer);
                model.addAttribute("selectedName", name);
                model.addAttribute("days", view.days(account, customer));
            });
        }
        return "zalo-chat";
    }
}
