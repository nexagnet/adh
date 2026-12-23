package vn.shop.crm.products;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.contact.ProductGroup;

import java.security.Principal;
import java.util.ArrayList;
import java.util.List;

/** Trang "Nhóm hàng": gán nhóm cho từng sản phẩm TikTok, duyệt đề xuất của AI, xem tên hàng đang rơi vào "Phụ kiện khác". */
@Controller
@RequestMapping("/product-groups")
public class ProductGroupController {

    private final ProductGroupService groups;
    private final ProductCatalog catalog;
    private final GoodsAnalysisService analysis;
    private final GoldenGoodsService golden;

    public ProductGroupController(ProductGroupService groups, ProductCatalog catalog, GoodsAnalysisService analysis,
                                  GoldenGoodsService golden) {
        this.groups = groups;
        this.catalog = catalog;
        this.analysis = analysis;
        this.golden = golden;
    }

    @PostMapping("/golden")
    public String saveGolden(@RequestParam String goods, @RequestParam(name = "group", required = false) List<String> names,
                             @RequestParam(defaultValue = "false") boolean exchange, Principal user, RedirectAttributes redirect) {
        golden.save(goods, parse(names), exchange, by(user));
        redirect.addFlashAttribute("done", "Đã lưu vào bộ tên hàng mẫu.");
        return "redirect:/product-groups#bo-mau";
    }

    @PostMapping("/golden/remove")
    public String removeGolden(@RequestParam String goods, RedirectAttributes redirect) {
        golden.remove(goods);
        redirect.addFlashAttribute("done", "Đã bỏ tên hàng này khỏi bộ mẫu.");
        return "redirect:/product-groups#bo-mau";
    }

    @PostMapping("/golden/score")
    public String scoreGolden(@RequestParam(required = false) String provider, Principal user, RedirectAttributes redirect) {
        golden.startScoring(provider, by(user));
        redirect.addFlashAttribute("done", "Đang chấm điểm ở nền. Trang tự làm mới.");
        return "redirect:/product-groups#bo-mau";
    }

    @PostMapping("/images")
    public String uploadImages(@RequestParam("files") List<org.springframework.web.multipart.MultipartFile> files, RedirectAttributes redirect)
            throws java.io.IOException {
        int n = 0;
        List<String> errors = new ArrayList<>();
        for (var file : files) {
            if (!file.isEmpty()) {
                try {
                    analysis.saveImage(file.getOriginalFilename(), file.getBytes());
                    n++;
                } catch (vn.shop.crm.common.ImportException e) {
                    errors.add(e.getMessage());
                }
            }
        }
        redirect.addFlashAttribute("done", "Đã lưu " + n + " ảnh mẫu." + (errors.isEmpty() ? "" : " Không lưu được: " + String.join(" ", errors)));
        return "redirect:/product-groups#anh-mau";
    }

    @PostMapping("/images/check")
    public String checkImages(@RequestParam(defaultValue = "3") int limit, RedirectAttributes redirect) {
        analysis.startImageCheck(limit);
        redirect.addFlashAttribute("done", "Jev đang xem ảnh ở nền. Trang tự làm mới.");
        return "redirect:/product-groups#anh-mau";
    }

    @PostMapping("/analysis/run")
    public String analyze(RedirectAttributes redirect) {
        analysis.startAnalysis();
        redirect.addFlashAttribute("done", "Đã bắt đầu phân tích chi tiết ở nền. Trang tự làm mới.");
        return "redirect:/product-groups#phan-tich";
    }

    @PostMapping("/analysis/clear")
    public String clearAnalysis(RedirectAttributes redirect) {
        analysis.clear();
        redirect.addFlashAttribute("done", "Đã xóa kết quả phân tích (tên cụm bạn đặt vẫn giữ).");
        return "redirect:/product-groups#phan-tich";
    }

    @PostMapping("/analysis/name")
    public String nameCluster(@RequestParam String cluster, @RequestParam(defaultValue = "") String name, Principal user,
                              RedirectAttributes redirect) {
        analysis.nameCluster(cluster, name, by(user));
        redirect.addFlashAttribute("done", "Đã lưu tên cụm.");
        return "redirect:/product-groups#phan-tich";
    }

    private static String by(Principal p) {
        return p == null ? "admin" : p.getName();
    }

    @GetMapping
    public String view(@RequestParam(defaultValue = "chua-gan") String show, Model model) {
        boolean onlyUnassigned = !"tat-ca".equals(show);
        model.addAttribute("overview", groups.overview());
        model.addAttribute("rows", groups.products(onlyUnassigned));
        model.addAttribute("show", onlyUnassigned ? "chua-gan" : "tat-ca");
        model.addAttribute("options", ProductGroupService.ASSIGNABLE);
        model.addAttribute("catalog", catalog.text());
        model.addAttribute("catalogMax", ProductCatalog.MAX_CHARS);
        model.addAttribute("jevOn", analysis.jevEnabled());
        model.addAttribute("jevProgress", analysis.progress());
        model.addAttribute("modelRows", analysis.models());
        model.addAttribute("imageCost", analysis.imageCostUsd());
        model.addAttribute("clusters", analysis.clusters(100));
        model.addAttribute("aiEnabled", groups.aiEnabled());
        model.addAttribute("providers", groups.providers());
        model.addAttribute("aiMisses", groups.aiMisses());
        model.addAttribute("goodsPreview", groups.goodsPreview());
        var runs = groups.goodsRuns();
        model.addAttribute("runs", runs);
        model.addAttribute("runningNow", runs.stream().anyMatch(ProductGroupService.RunRow::running));
        model.addAttribute("lowConfidence", groups.lowConfidence(30));
        model.addAttribute("runMin", (int) Math.round(ProductGroupService.RUN_MIN_CONFIDENCE * 100));
        model.addAttribute("otherGoods", groups.otherGoods(30));
        model.addAttribute("noGoods", groups.shipmentsWithoutGoods());
        model.addAttribute("bulkMin", (int) Math.round(ProductGroupService.BULK_AI_MIN * 100));
        model.addAttribute("goldenRows", golden.examples());
        model.addAttribute("goldenCandidates", golden.candidates(20));
        model.addAttribute("goldenScores", golden.scores());
        model.addAttribute("goldenProgress", golden.progress());
        model.addAttribute("goldenMin", GoldenGoodsService.MIN_FOR_GATE);
        return "product-groups";
    }

    @PostMapping("/assign")
    public String assign(@RequestParam String key, @RequestParam(name = "group", required = false) List<String> names,
                         Principal user, RedirectAttributes redirect) {
        groups.assign(key, parse(names), by(user));
        redirect.addFlashAttribute("done", "Đã lưu nhóm hàng cho sản phẩm. Khách hàng và bộ lọc dùng nhóm mới ngay.");
        return "redirect:/product-groups";
    }

    @PostMapping("/unassign")
    public String unassign(@RequestParam String key, RedirectAttributes redirect) {
        groups.unassign(key);
        redirect.addFlashAttribute("done", "Đã bỏ gán: các đơn của sản phẩm này quay về phân loại theo từ khóa.");
        return "redirect:/product-groups?show=tat-ca";
    }

    @PostMapping("/accept-ai")
    public String acceptAi(@RequestParam String key, Principal user, RedirectAttributes redirect) {
        redirect.addFlashAttribute("done", groups.acceptAi(key, by(user)) ? "Đã duyệt đề xuất của AI." : "Sản phẩm này không còn đề xuất nào để duyệt.");
        return "redirect:/product-groups";
    }

    @PostMapping("/dismiss-ai")
    public String dismissAi(@RequestParam String key, RedirectAttributes redirect) {
        groups.dismissAi(key);
        redirect.addFlashAttribute("done", "Đã bỏ đề xuất của AI.");
        return "redirect:/product-groups";
    }

    @PostMapping("/accept-ai-all")
    public String acceptAiAll(Principal user, RedirectAttributes redirect) {
        redirect.addFlashAttribute("done", "Đã duyệt " + groups.acceptConfidentAi(by(user)) + " đề xuất AI chắc chắn.");
        return "redirect:/product-groups";
    }

    @PostMapping("/accept-keywords")
    public String acceptKeywords(Principal user, RedirectAttributes redirect) {
        redirect.addFlashAttribute("done", "Đã duyệt " + groups.acceptKeywordGuesses(by(user)) + " sản phẩm theo gợi ý từ khóa (áo điều hòa, pin).");
        return "redirect:/product-groups";
    }

    @PostMapping("/ask-ai")
    public String askAi(@RequestParam(required = false) String provider, RedirectAttributes redirect) {
        ProductGroupService.AiRun run = groups.askAi(provider, 4);
        String msg;
        if (!run.aiOn()) {
            msg = "AI đang tắt hoặc chưa cấu hình ở máy chủ (APP_AI_ENABLED với DeepSeek, hoặc khóa Jev).";
        } else if (run.stoppedEarly()) {
            msg = "AI không trả lời được (hết lượt hôm nay, đang nghỉ do lỗi hoặc lỗi kết nối). Đã có " + run.suggested() + " đề xuất; thử lại sau.";
        } else {
            msg = "Đã hỏi AI " + run.asked() + " sản phẩm, có " + run.suggested() + " đề xuất chờ bạn duyệt.";
        }
        redirect.addFlashAttribute("done", msg);
        return "redirect:/product-groups";
    }

    @PostMapping("/reset-ai-misses")
    public String resetAiMisses(RedirectAttributes redirect) {
        int n = groups.resetAiMisses();
        redirect.addFlashAttribute("done", n == 0 ? "Không có sản phẩm nào cần hỏi lại."
                : "Đã cho phép hỏi lại " + n + " sản phẩm. Bấm «Nhờ AI đề xuất» để hỏi.");
        return "redirect:/product-groups";
    }

    @PostMapping("/catalog")
    public String saveCatalog(@RequestParam(defaultValue = "") String text, Principal user, RedirectAttributes redirect) {
        catalog.save(text, by(user));
        redirect.addFlashAttribute("done", "Đã lưu thông tin hàng cho AI. Các lần nhờ AI xếp nhóm từ giờ sẽ đọc kèm.");
        return "redirect:/product-groups#thong-tin-hang";
    }

    @PostMapping("/goods-run")
    public String startGoodsRun(@RequestParam(required = false) String provider, @RequestParam(defaultValue = "false") boolean shadow,
                                Principal user, RedirectAttributes redirect) {
        groups.startGoodsRun(provider, by(user), shadow);
        redirect.addFlashAttribute("done", shadow
                ? "Đã bắt đầu chạy xem trước ở nền: chưa có tác dụng gì. Xong thì duyệt các tên AI và từ khóa lệch nhau, rồi bấm Bật dùng thật."
                : "Đã bắt đầu chạy phân loại một lần ở nền. Trang tự làm mới; xong sẽ hiện kết quả và nút Hoàn tác.");
        return "redirect:/product-groups#chay-mot-lan";
    }

    @PostMapping("/goods-run/{id}/activate")
    public String activateGoodsRun(@org.springframework.web.bind.annotation.PathVariable long id, RedirectAttributes redirect) {
        int n = groups.activateGoodsRun(id);
        redirect.addFlashAttribute("done", "Đã bật dùng thật " + n + " tên hàng mà AI và từ khóa khớp nhau. Các tên lệch nhau vẫn chờ bạn duyệt từng tên.");
        return "redirect:/product-groups#chay-mot-lan";
    }

    @PostMapping("/goods-run/{id}/undo")
    public String undoGoodsRun(@org.springframework.web.bind.annotation.PathVariable long id, RedirectAttributes redirect) {
        groups.undoGoodsRun(id);
        redirect.addFlashAttribute("done", "Đã hoàn tác lần chạy: phân loại quay về TikTok hoặc từ khóa như trước.");
        return "redirect:/product-groups#chay-mot-lan";
    }

    @PostMapping("/goods-approve")
    public String approveGoods(@RequestParam String goods, RedirectAttributes redirect) {
        redirect.addFlashAttribute("done", groups.approveGoods(goods) ? "Đã duyệt kết quả AI cho tên hàng này." : "Kết quả này không còn chờ duyệt.");
        return "redirect:/product-groups#chay-mot-lan";
    }

    private static List<ProductGroup> parse(List<String> names) {
        List<ProductGroup> out = new ArrayList<>();
        if (names != null) {
            for (String n : names) {
                try {
                    out.add(ProductGroup.valueOf(n));
                } catch (IllegalArgumentException ignored) {
                    // tên lạ: bỏ qua, dịch vụ sẽ báo nếu không còn nhóm nào
                }
            }
        }
        return out;
    }
}
