package vn.shop.crm.order;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.security.Principal;

/** Trang "Bảng giá". */
@Controller
public class ProductController {

    private final ProductService products;

    public ProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping("/products")
    public String list(Model model) {
        model.addAttribute("products", products.all());
        model.addAttribute("changes", products.recentChanges(20));
        return "products";
    }

    @PostMapping("/products")
    public String create(@RequestParam String name, @RequestParam(required = false) String variant, @RequestParam String price,
                         @RequestParam(required = false) String groupPrice, @RequestParam(required = false) Integer weightGram,
                         Principal principal, RedirectAttributes redirect) {
        products.create(name, variant, price, groupPrice, weightGram, principal.getName());
        redirect.addFlashAttribute("flash", "Đã thêm mặt hàng.");
        return "redirect:/products";
    }

    @PostMapping("/products/{id}/update")
    public String update(@PathVariable long id, @RequestParam String name, @RequestParam(required = false) String variant,
                         @RequestParam String price, @RequestParam(required = false) String groupPrice,
                         @RequestParam(required = false) Integer weightGram, Principal principal, RedirectAttributes redirect) {
        products.update(id, name, variant, price, groupPrice, weightGram, principal.getName());
        redirect.addFlashAttribute("flash", "Đã lưu mặt hàng.");
        return "redirect:/products";
    }

    @PostMapping("/products/{id}/stock")
    public String stock(@PathVariable long id, @RequestParam boolean inStock, Principal principal, RedirectAttributes redirect) {
        products.setInStock(id, inStock, principal.getName());
        redirect.addFlashAttribute("flash", inStock ? "Đã ghi còn hàng." : "Đã ghi hết hàng: không chọn được khi lập đơn.");
        return "redirect:/products";
    }

    @PostMapping("/products/changes/{id}/undo")
    public String undo(@PathVariable long id, Principal principal, RedirectAttributes redirect) {
        products.undo(id, principal.getName());
        redirect.addFlashAttribute("flash", "Đã hoàn tác.");
        return "redirect:/products";
    }

    @PostMapping("/products/{id}/active")
    public String active(@PathVariable long id, @RequestParam boolean active, Principal principal, RedirectAttributes redirect) {
        products.setActive(id, active, principal.getName());
        redirect.addFlashAttribute("flash", active ? "Đã bán lại mặt hàng." : "Đã ngừng bán mặt hàng.");
        return "redirect:/products";
    }
}
