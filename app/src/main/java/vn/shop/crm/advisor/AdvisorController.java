package vn.shop.crm.advisor;

import org.springframework.stereotype.Controller;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.CampaignPreview;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.zalo.ZaloMessageService;

/**
 * Trang "Đề xuất của AI" (D21): bấm nhờ AI đề xuất, xem lý do và số liệu đã gửi, duyệt (tạo chiến dịch CHƯA duyệt tự gửi) hoặc bỏ qua.
 * Controller này không gọi Zalo và không gửi tin nào.
 */
@Controller
class AdvisorController {

    private final AdvisorService advisor;
    private final ProposalService proposals;
    private final AdvisorNotes notes;
    private final ShopProfile shop;
    private final AdvisorStore store;
    private final TaskExecutor executor;
    private final CampaignPreview preview;
    private final InviteService invites;
    private final ZaloMessageService messages;
    private final FailureStats failureStats;
    @org.springframework.beans.factory.annotation.Value("${app.advisor.min-hot-temp:30}")
    private int minHotTemp = ProposalValidator.DEFAULT_MIN_HOT_TEMP;

    AdvisorController(AdvisorService advisor, ProposalService proposals, AdvisorNotes notes, ShopProfile shop,
                      AdvisorStore store, @Qualifier("applicationTaskExecutor") TaskExecutor executor, CampaignPreview preview,
                      InviteService invites, ZaloMessageService messages, FailureStats failureStats) {
        this.messages = messages;
        this.failureStats = failureStats;
        this.preview = preview;
        this.invites = invites;
        this.shop = shop;
        this.advisor = advisor;
        this.proposals = proposals;
        this.notes = notes;
        this.store = store;
        this.executor = executor;
    }

    @GetMapping("/advisor")
    String page(@RequestParam(required = false) Long job, Model model) {
        model.addAttribute("enabled", advisor.enabled());
        var active = store.active();
        model.addAttribute("activeJob", active.orElse(null));
        java.util.Optional.ofNullable(job).or(store::latest)
                .flatMap(proposals::run).ifPresent(detail -> model.addAttribute("job", detail.run()));
        var open = proposals.open();
        model.addAttribute("open", open);
        var previews = previews(open);
        model.addAttribute("previews", previews);
        model.addAttribute("lights", lights(open, previews));
        model.addAttribute("schedules", schedules(open, previews));
        model.addAttribute("heats", heats(open));
        model.addAttribute("effectiveCaps", effectiveCaps(open));
        model.addAttribute("histories", histories(open));
        model.addAttribute("lastCampaigns", lastCampaigns(open));
        model.addAttribute("historyAll", open.isEmpty() ? null : safeHistory(null));
        model.addAttribute("messageLines", messageLines(open.isEmpty()));
        model.addAttribute("decided", proposals.decided());
        model.addAttribute("runs", proposals.runs());
        model.addAttribute("track", proposals.track());
        model.addAttribute("shop", shop.load());
        model.addAttribute("goals", ShopProfile.goalOptions());
        model.addAttribute("shopMax", ShopProfile.MAX_LENGTH);
        model.addAttribute("notes", notes.active());
        model.addAttribute("noteMax", AdvisorNotes.MAX_LENGTH);
        model.addAttribute("noteMaxActive", AdvisorNotes.MAX_ACTIVE);
        model.addAttribute("noteDefaultExpiry", java.time.LocalDate.now(AdvisorSnapshotService.ZONE).plusDays(14));
        model.addAttribute("noteMaxExpiry", java.time.LocalDate.now(AdvisorSnapshotService.ZONE).plusDays(AdvisorNotes.MAX_DAYS));
        return "advisor";
    }

    /**
     * Số khách khớp THẬT lúc này cho từng đề xuất đang chờ, dùng đúng phần xem trước của form tạo chiến dịch tay ({@link CampaignPreview}) và đúng bộ lọc
     * mà nút Triển khai sẽ dùng. CHỈ ĐẾM: không ghi gì, không chạm Zalo. Lỗi đếm không làm hỏng trang.
     */
    private java.util.Map<Long, CampaignPreview.Result> previews(java.util.List<ProposalService.Proposal> open) {
        java.util.Map<Long, CampaignPreview.Result> out = new java.util.HashMap<>();
        for (ProposalService.Proposal p : open) {
            try {
                out.put(p.id(), preview.preview(p.area(), p.batchSize(), p.fullFilter()));
            } catch (RuntimeException e) {
                out.put(p.id(), CampaignPreview.Result.failed("Chưa đếm được lúc này, bạn thử tải lại trang."));
            }
        }
        return out;
    }

    /** Nhịp gửi theo số khách sẽ nhắn (lấy từ số khớp thật nếu đếm được, không thì theo lô đề xuất). */
    private java.util.Map<Long, ProposalCard.Schedule> schedules(java.util.List<ProposalService.Proposal> open,
                                                                java.util.Map<Long, CampaignPreview.Result> previews) {
        java.util.Map<Long, ProposalCard.Schedule> out = new java.util.HashMap<>();
        for (ProposalService.Proposal p : open) {
            out.put(p.id(), ProposalCard.schedule(p.startOn(), p.endOn(), p.weekdays(), effectiveCap(p), willInvite(p, previews)));
        }
        return out;
    }

    /** Hạn mức ngày thật sẽ áp dụng: khi triển khai, hạn mức AI đề xuất bị kẹp về trần hệ thống nếu cao hơn ({@code CampaignPolicy.saveClamped}). */
    private int effectiveCap(ProposalService.Proposal p) {
        try {
            return Math.max(1, Math.min(messages.limits().daily(), p.dailyCap()));
        } catch (RuntimeException e) {
            return p.dailyCap();
        }
    }

    private java.util.Map<Long, Integer> effectiveCaps(java.util.List<ProposalService.Proposal> open) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>();
        for (ProposalService.Proposal p : open) {
            out.put(p.id(), effectiveCap(p));
        }
        return out;
    }

    /** Phễu các lần mời trước ở khu vực của từng đề xuất; lỗi đếm thì bỏ phần so sánh của thẻ đó. */
    private java.util.Map<Long, ProposalService.History> histories(java.util.List<ProposalService.Proposal> open) {
        java.util.Map<Long, ProposalService.History> out = new java.util.HashMap<>();
        for (ProposalService.Proposal p : open) {
            var h = safeHistory(p.area());
            if (h != null) {
                out.put(p.id(), h);
            }
        }
        return out;
    }

    /** Chiến dịch gần nhất ở khu vực của từng đề xuất; lỗi đếm thì bỏ dòng đó của thẻ. */
    private java.util.Map<Long, ProposalService.LastCampaign> lastCampaigns(java.util.List<ProposalService.Proposal> open) {
        java.util.Map<Long, ProposalService.LastCampaign> out = new java.util.HashMap<>();
        for (ProposalService.Proposal p : open) {
            try {
                proposals.lastCampaign(p.area()).ifPresent(c -> out.put(p.id(), c));
            } catch (RuntimeException e) {
                // không đếm được thì thẻ vẫn có dòng theo khu vực
            }
        }
        return out;
    }

    private ProposalService.History safeHistory(String area) {
        try {
            return proposals.history(area);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private java.util.Map<Long, ProposalCard.Light> heats(java.util.List<ProposalService.Proposal> open) {
        java.util.Map<Long, ProposalCard.Light> out = new java.util.HashMap<>();
        for (ProposalService.Proposal p : open) {
            out.put(p.id(), ProposalCard.heat(p.hotTemp(), minHotTemp));
        }
        return out;
    }

    private java.util.Map<Long, ProposalCard.Light> lights(java.util.List<ProposalService.Proposal> open,
                                                          java.util.Map<Long, CampaignPreview.Result> previews) {
        java.util.Map<Long, ProposalCard.Light> out = new java.util.HashMap<>();
        java.util.Map<String, FailureStats.AreaRate> rates;
        try {
            rates = open.isEmpty() ? java.util.Map.of() : failureStats.rateByArea();
        } catch (RuntimeException e) {
            rates = java.util.Map.of(); // không đếm được tỉ lệ lỗi thì đèn vẫn tính bằng các số còn lại
        }
        for (ProposalService.Proposal p : open) {
            try {
                var pv = previews.get(p.id());
                int matched = pv != null && pv.ok() ? (int) Math.min(Integer.MAX_VALUE, pv.matched()) : p.batchSize();
                out.put(p.id(), ProposalCard.light(proposals.sentInArea(p.area()), matched, p.batchSize(), p.confidenceCapped(), p.hotTemp(), minHotTemp,
                        rates.get(p.area())));
            } catch (RuntimeException e) {
                // không đếm được lịch sử thì không hiện đèn, các phần còn lại của thẻ vẫn dùng được
            }
        }
        return out;
    }

    private static int willInvite(ProposalService.Proposal p, java.util.Map<Long, CampaignPreview.Result> previews) {
        var pv = previews.get(p.id());
        return pv != null && pv.ok() ? (int) Math.min(Integer.MAX_VALUE, pv.willInvite()) : p.batchSize();
    }

    /** Tin 1 mặc định hiện tại, ghép với tên ví dụ, mỗi dòng là một tin Zalo (đúng cách bộ nối gửi). AI không viết tin này. */
    private java.util.List<String> messageLines(boolean skip) {
        if (skip) {
            return java.util.List.of();
        }
        try {
            return java.util.Arrays.stream(invites.render(invites.defaultTemplate(), "Lan", "[link mời]").split("\\R"))
                    .map(String::strip).filter(l -> !l.isEmpty()).limit(4).toList();
        } catch (RuntimeException e) {
            return java.util.List.of();
        }
    }

    @GetMapping("/advisor/runs/{id}")
    String run(@PathVariable long id, Model model) {
        model.addAttribute("detail", proposals.run(id).orElseThrow(() -> new ImportException("Không tìm thấy lượt nhờ AI.")));
        return "advisor-run";
    }

    /** Chỉ người bấm mới gọi AI; tắt, hết lượt hay lỗi thì báo lại ngay trên trang. */
    @PostMapping("/advisor/run")
    String ask(RedirectAttributes redirect) {
        try {
            var job = advisor.reserve(ContactService.actor());
            if (job.started()) {
                try {
                    executor.execute(() -> advisor.process(job.id()));
                } catch (org.springframework.core.task.TaskRejectedException e) {
                    advisor.fail(job.id(), "{}");
                }
            }
            redirect.addAttribute("job", job.id());
        } catch (ImportException e) {
            redirect.addFlashAttribute("flashBad", e.getMessage());
        }
        return "redirect:/advisor";
    }

    @GetMapping("/advisor/status/{id}")
    ResponseEntity<java.util.Map<String, Boolean>> processing(@PathVariable long id) {
        boolean running = store.active().filter(active -> active == id).isPresent();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(java.util.Map.of("running", running));
    }

    /** Chủ shop khai hồ sơ cửa hàng (ô để trống là xóa ô đó). Chỉ lưu chữ; không gọi AI, không gửi gì. */
    @PostMapping("/advisor/shop")
    String saveShop(@RequestParam(defaultValue = "") String products, @RequestParam(defaultValue = "") String season,
                    @RequestParam(defaultValue = "") String offer, @RequestParam(defaultValue = "") String goal,
                    @RequestParam(defaultValue = "") String avoid, RedirectAttributes redirect) {
        try {
            shop.save(products, season, offer, goal, avoid, ContactService.actor());
            redirect.addFlashAttribute("flash", "Đã lưu hồ sơ cửa hàng. Lần nhờ AI đề xuất tới, AI sẽ đọc hồ sơ này.");
        } catch (ImportException e) {
            redirect.addFlashAttribute("flashBad", e.getMessage());
        }
        return "redirect:/advisor";
    }

    /** Chủ shop thêm một ghi chú cho AI (có ngày hết hạn). Chỉ lưu chữ; không gọi AI, không gửi gì. */
    @PostMapping("/advisor/notes")
    String addNote(@RequestParam String body, @RequestParam String expiresOn, RedirectAttributes redirect) {
        try {
            java.time.LocalDate exp;
            try {
                exp = java.time.LocalDate.parse(expiresOn.strip());
            } catch (java.time.DateTimeException e) {
                throw new ImportException("Ngày hết hạn không hợp lệ.");
            }
            notes.add(body, exp, ContactService.actor());
            redirect.addFlashAttribute("flash", "Đã lưu ghi chú. Lần nhờ AI đề xuất tới, AI sẽ đọc ghi chú này cho đến hết ngày "
                    + exp.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) + ".");
        } catch (ImportException e) {
            redirect.addFlashAttribute("flashBad", e.getMessage());
        }
        return "redirect:/advisor";
    }

    @PostMapping("/advisor/notes/{id}/remove")
    String removeNote(@PathVariable long id, RedirectAttributes redirect) {
        notes.remove(id, ContactService.actor());
        redirect.addFlashAttribute("flash", "Đã gỡ ghi chú: AI sẽ không đọc ghi chú này nữa.");
        return "redirect:/advisor";
    }

    @PostMapping("/advisor/proposals/{id}/approve")
    String approve(@PathVariable long id, RedirectAttributes redirect) {
        try {
            long campaignId = proposals.approve(id, ContactService.actor());
            redirect.addFlashAttribute("flash", "Đã triển khai: chiến dịch được tạo theo đề xuất của AI. Chưa có tin nào được gửi: "
                    + "bạn kiểm tra danh sách khách và lịch rồi mới duyệt cho hệ thống tự gửi. Ngày bắt đầu, khung giờ và hạn mức ngày AI gợi ý đã được đặt vào chiến dịch "
                    + "(luôn trong giới hạn chung của hệ thống); bạn chỉnh được ở mục Lịch và nhịp riêng.");
            return "redirect:/campaigns/" + campaignId;
        } catch (ImportException e) {
            redirect.addFlashAttribute("flashBad", e.getMessage());
            return "redirect:/advisor";
        }
    }

    @PostMapping("/advisor/proposals/{id}/reject")
    String reject(@PathVariable long id, @RequestParam(required = false) String note, RedirectAttributes redirect) {
        try {
            proposals.reject(id, ContactService.actor(), note);
            redirect.addFlashAttribute("flash", "Đã bỏ qua đề xuất.");
        } catch (ImportException e) {
            redirect.addFlashAttribute("flashBad", e.getMessage());
        }
        return "redirect:/advisor";
    }
}
