package vn.shop.crm.imports;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.common.ImportException;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

/** Nhập file đơn hàng xuất từ TikTok Seller Center: tải lên, chọn cột, xem trước, xác nhận. Xem {@link TikTokImportService}. */
@Controller
@RequestMapping("/imports/tiktok")
public class TikTokController {

    private static final String COLUMN_PREFIX = "col_";

    private final TikTokImportService tiktok;

    public TikTokController(TikTokImportService tiktok) {
        this.tiktok = tiktok;
    }

    @GetMapping
    public String form(Model model) {
        model.addAttribute("past", tiktok.past());
        return "tiktok-new";
    }

    @PostMapping
    public String upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new ImportException("Chưa chọn file hoặc file rỗng.");
        }
        long id = tiktok.createBatch(file.getOriginalFilename(), file.getBytes());
        return "redirect:/imports/tiktok/" + id + "/mapping";
    }

    @GetMapping("/{id}/mapping")
    public String mapping(@PathVariable long id, @RequestParam(required = false) Integer headerRow, Model model) {
        TikTokImportService.FileView view = tiktok.open(id, headerRow);
        if (view.committed()) {
            return "redirect:/imports/tiktok";
        }
        model.addAttribute("view", view);
        model.addAttribute("fields", java.util.Arrays.stream(TikTokImportService.Field.values()).filter(f -> !f.buyer()).toList());
        model.addAttribute("buyerFields", java.util.Arrays.stream(TikTokImportService.Field.values()).filter(TikTokImportService.Field::buyer).toList());
        model.addAttribute("selected", view.suggested());
        return "tiktok-mapping";
    }

    @PostMapping("/{id}/preview")
    public String preview(@PathVariable long id, @RequestParam Map<String, String> form, Model model) {
        TikTokImportService.Mapping mapping = toMapping(form);
        model.addAttribute("batchId", id);
        model.addAttribute("report", tiktok.preview(id, mapping));
        model.addAttribute("mapping", mapping);
        model.addAttribute("filename", tiktok.open(id, mapping.headerRow()).filename());
        return "tiktok-preview";
    }

    @PostMapping("/{id}/commit")
    public String commit(@PathVariable long id, @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        TikTokImportService.Mapping mapping = toMapping(form);
        TikTokImportService.Report report = tiktok.commit(id, mapping);
        redirect.addFlashAttribute("result", report);
        if (report.buyers() != null) {
            redirect.addFlashAttribute("buyerReport", report.buyers());
            return "redirect:/tiktok/buyers";
        }
        return "redirect:/product-groups";
    }

    private static TikTokImportService.Mapping toMapping(Map<String, String> form) {
        int headerRow;
        try {
            headerRow = Integer.parseInt(form.getOrDefault("headerRow", "1").strip());
        } catch (NumberFormatException e) {
            throw new ImportException("Dòng tiêu đề phải là một số.");
        }
        boolean saveBuyers = "true".equals(form.get("saveBuyers")) || "on".equals(form.get("saveBuyers"));
        Map<TikTokImportService.Field, String> columns = new EnumMap<>(TikTokImportService.Field.class);
        for (TikTokImportService.Field f : TikTokImportService.Field.values()) {
            String v = form.get(COLUMN_PREFIX + f.name());
            if (v != null && !v.isBlank() && (saveBuyers || !f.buyer())) {
                columns.put(f, v.strip());
            }
        }
        return new TikTokImportService.Mapping(headerRow, columns, saveBuyers);
    }
}
