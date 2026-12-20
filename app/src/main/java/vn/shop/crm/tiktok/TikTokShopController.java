package vn.shop.crm.tiktok;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.products.ProductGroupService;

/** Màn "Sản phẩm gian hàng TikTok" và "Khách TikTok" (18/12/2026). Chỉ xem; khách TikTok không đi vào luồng mời Zalo. */
@Controller
@RequestMapping("/tiktok")
public class TikTokShopController {

    private final TikTokShopService shop;
    private final TikTokBuyerService buyers;

    public TikTokShopController(TikTokShopService shop, TikTokBuyerService buyers) {
        this.shop = shop;
        this.buyers = buyers;
    }

    @GetMapping("/products")
    public String products(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String group, Model model) {
        model.addAttribute("overview", shop.overview());
        model.addAttribute("rows", shop.products(q, group));
        model.addAttribute("q", q);
        model.addAttribute("group", group);
        model.addAttribute("groupOptions", ProductGroupService.ASSIGNABLE);
        model.addAttribute("unassignedKey", TikTokShopService.UNASSIGNED);
        return "tiktok-products";
    }

    @GetMapping("/buyers")
    public String buyers(@RequestParam(defaultValue = "") String q, Model model) {
        model.addAttribute("overview", buyers.overview());
        model.addAttribute("rows", buyers.buyers(q));
        model.addAttribute("q", q);
        return "tiktok-buyers";
    }

    @PostMapping("/buyers/{id}/delete")
    public String delete(@PathVariable long id, RedirectAttributes redirect) {
        redirect.addFlashAttribute("done", buyers.delete(id) ? "Đã xóa khách TikTok này khỏi danh sách." : "Không tìm thấy khách này.");
        return "redirect:/tiktok/buyers";
    }
}
