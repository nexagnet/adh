package vn.shop.crm.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.contact.ExchangeMarkers;
import vn.shop.crm.contact.ExchangeSuggester;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Trang "Nhận biết đơn đổi": nhờ AI gợi ý từ khóa dấu hiệu đơn đổi, xem số đơn/khách khớp, rồi người tick và lưu.
 * AI chỉ gợi ý; chỉ các từ đã tick mới được thêm vào cách nhận biết (không bớt từ đang có).
 */
@Controller
@RequestMapping("/exchange-markers")
public class ExchangeSuggestController {

    private static final Pattern WORD = Pattern.compile("\\p{L}{2,30}");

    private final ExchangeSuggester suggester;
    private final ExchangeMarkers markers;

    public ExchangeSuggestController(ExchangeSuggester suggester, ExchangeMarkers markers) {
        this.suggester = suggester;
        this.markers = markers;
    }

    @GetMapping
    public String view(Model model) {
        fill(model);
        model.addAttribute("asked", false);
        model.addAttribute("candidates", List.of());
        return "exchange-markers";
    }

    @PostMapping("/suggest")
    public String suggest(Model model) {
        fill(model);
        var found = suggester.suggest();
        model.addAttribute("asked", true);
        model.addAttribute("candidates", found);
        return "exchange-markers";
    }

    /** Thêm các từ đã tick (dạng NGUON:từ) vào cách nhận biết hiện có. */
    @PostMapping("/apply")
    public String apply(@RequestParam(name = "pick", required = false) List<String> pick, RedirectAttributes redirect) {
        Map<ExchangeSuggester.Source, List<String>> picked = new EnumMap<>(ExchangeSuggester.Source.class);
        if (pick != null) {
            for (String p : pick) {
                int at = p.indexOf(':');
                if (at <= 0) {
                    continue;
                }
                String word = p.substring(at + 1).strip();
                if (!WORD.matcher(word).matches()) {
                    continue;
                }
                try {
                    picked.computeIfAbsent(ExchangeSuggester.Source.valueOf(p.substring(0, at)), k -> new ArrayList<>()).add(word.toLowerCase(java.util.Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                    // nguồn lạ: bỏ qua
                }
            }
        }
        suggester.apply(picked, markers, ContactService.actor());
        redirect.addFlashAttribute("saved", true);
        return "redirect:/exchange-markers";
    }

    private void fill(Model model) {
        model.addAttribute("aiAvailable", suggester.available());
        model.addAttribute("current", markers.get());
    }
}
