package vn.shop.crm.zalo;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;

/** Công tắc "Tự bật dùng chung khi khách đang chờ" (chỉ OWNER: đường /zalo/** đã khóa ở SecurityConfig). */
@Controller
@RequestMapping("/zalo/shared-groups-auto")
public class ZaloSharedGroupAutoController {
    private final ZaloSharedGroupAuto auto;

    public ZaloSharedGroupAutoController(ZaloSharedGroupAuto auto) {
        this.auto = auto;
    }

    @PostMapping
    public String set(@RequestParam boolean on, Principal user, RedirectAttributes redirect) {
        auto.setEnabled(on, user.getName());
        redirect.addFlashAttribute("flash", on
                ? "Đã bật tự bật dùng chung khi có khách chờ. Hệ thống làm chậm, mỗi lần một nhóm, trong giờ gửi."
                : "Đã tắt tự bật dùng chung. Các nhóm đã bật vẫn giữ nguyên.");
        return "redirect:/groups";
    }
}
