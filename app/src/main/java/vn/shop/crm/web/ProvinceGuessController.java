package vn.shop.crm.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.geo.ProvinceGuessService;

import java.util.List;

/**
 * Trang "Đoán tỉnh bằng AI": khách chưa rõ tỉnh (quy tắc không đoán được). Nút "Nhờ AI đoán" gửi phần đuôi địa chỉ (đã bỏ số nhà, đường,
 * chữ số) cho Jev; kết quả hiện kèm nhãn "AI đoán" và chỉ được dùng khi người tick xác nhận.
 */
@Controller
@RequestMapping("/province-guesses")
public class ProvinceGuessController {

    private final ProvinceGuessService service;

    public ProvinceGuessController(ProvinceGuessService service) {
        this.service = service;
    }

    @GetMapping
    public String view(Model model) {
        model.addAttribute("aiAvailable", service.available());
        model.addAttribute("unknownCount", service.unknownCount());
        model.addAttribute("pending", service.pending());
        model.addAttribute("maxPerRun", ProvinceGuessService.MAX_PER_RUN);
        return "province-guesses";
    }

    @PostMapping("/run")
    public String run(RedirectAttributes redirect) {
        var r = service.run();
        redirect.addFlashAttribute("asked", r.asked());
        redirect.addFlashAttribute("guessed", r.guessed());
        return "redirect:/province-guesses";
    }

    @PostMapping("/accept")
    public String accept(@RequestParam(name = "pick", required = false) List<Long> pick, RedirectAttributes redirect) {
        redirect.addFlashAttribute("accepted", pick == null ? 0 : service.accept(pick, ContactService.actor()));
        return "redirect:/province-guesses";
    }

    @PostMapping("/reject")
    public String reject(@RequestParam(name = "pick", required = false) List<Long> pick, RedirectAttributes redirect) {
        redirect.addFlashAttribute("rejected", pick == null ? 0 : service.reject(pick, ContactService.actor()));
        return "redirect:/province-guesses";
    }
}
