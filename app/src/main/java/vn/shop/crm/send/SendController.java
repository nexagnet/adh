package vn.shop.crm.send;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.invite.InviteService;

/** Chạy thử (không gửi gì) và các đường dẫn cũ đã chuyển hướng. */
@Controller
public class SendController {

    private final SendService send;
    private final InviteService invites;
    private final MockSender mock;

    public SendController(SendService send, InviteService invites, MockSender mock) {
        this.send = send;
        this.invites = invites;
        this.mock = mock;
    }

    /** Trang cũ "Cài đặt gửi tin" đã gộp vào trang Zalo tài khoản phụ (D18); giữ đường dẫn cũ để dấu trang không chết. */
    @GetMapping("/sending")
    public String settings() {
        return "redirect:/zalo?tab=thu#gui-tay";
    }

    @PostMapping("/campaigns/{id}/dry-run")
    public String dryRun(@PathVariable long id, RedirectAttributes redirect) {
        SendService.BatchResult result = send.runBatch(id, mock, invites.maxBatch());
        redirect.addFlashAttribute("flash", "Chạy thử xong, KHÔNG gửi gì. " + result.summary()
                + " Xem chi tiết ở mục Gửi tin.");
        return "redirect:/campaigns/" + id;
    }

    /** Màn "Lô nhắn hôm nay" (nhắn tay) đã bỏ khi tự gửi chạy thật; giữ đường dẫn cũ để dấu trang không chết. */
    @GetMapping("/today")
    public String today() {
        return "redirect:/campaigns";
    }

    /** Màn "Chờ vào nhóm" (đánh dấu tay) đã bỏ; việc khách chờ vào nhóm nay xem ở trang Zalo, tab Nhóm. */
    @GetMapping("/friends")
    public String friends() {
        return "redirect:/zalo?tab=nhom";
    }
}
