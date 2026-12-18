package vn.shop.crm.inbox;

import org.springframework.stereotype.Service;
import vn.shop.crm.zalo.ZaloInboundStore;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gom mọi việc cần người thật xử lý ở TIN NHẮN RIÊNG thành một danh sách theo KHÁCH, để trang "Tin nhắn khách" hiện việc ngay cạnh cuộc trò chuyện
 * (chủ dự án 16/12/2026: "tích hợp việc cần xử lý vào lịch sử tin nhắn. giao diện đang khó hiểu quá"). CHỈ ĐỌC: lớp này chỉ gọi các hàm đọc sẵn có của
 * từng loại việc, không đổi trạng thái việc nào, không gửi gì. Các nút xử lý vẫn đi qua đúng các đường POST cũ ở {@code /handoffs/...}.
 */
@Service
public class InboxBoard {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Mọi việc đang mở, đọc một lần cho một lần mở trang. */
    public record Board(List<SafetyWatch.Alert> safety, List<ZaloInboundStore.Stuck> stuck, List<RefusalReviewService.Row> held,
                        List<WarrantyService.Row> warranty, List<ReplyService.Row> replies, Map<Long, ReplyService.Hint> hints,
                        List<ComebackService.Row> comebacks) {

        /** Chỉ các việc của một khách. */
        public Board forCustomer(long customerId) {
            return new Board(safety.stream().filter(a -> a.customerId() == customerId).toList(),
                    stuck.stream().filter(s -> s.customerId() == customerId).toList(),
                    held.stream().filter(r -> r.customerId() == customerId).toList(),
                    warranty.stream().filter(w -> w.customerId() == customerId).toList(),
                    replies.stream().filter(r -> r.customerId() == customerId).toList(), hints,
                    comebacks.stream().filter(r -> r.customerId() == customerId).toList());
        }

        public int size() {
            return safety.size() + stuck.size() + held.size() + warranty.size() + replies.size() + comebacks.size();
        }

        public boolean isEmpty() {
            return size() == 0;
        }
    }

    /** Một nhãn ngắn cho dòng khách: chữ và màu (bad, warn, info). */
    public record Tag(String text, String tone) {
    }

    /**
     * Một khách đang có việc. {@code accountId} là tài khoản Zalo phụ của việc nếu biết (để mở đúng cuộc trò chuyện), null nếu việc không ghi.
     * {@code rank} nhỏ là gấp hơn: an toàn pin 0, tin kẹt 1, nghi từ chối hoặc gấp 2, bình thường 3 đến 4.
     */
    public record Waiting(long customerId, String name, Long accountId, LocalDateTime at, List<Tag> tags, String excerpt, int rank,
                          LocalDateTime since, boolean overdue) {
    }

    /** Việc mở quá chừng này thì gắn dấu "Quá 24 giờ" (rà soát 15/12/2026, việc 2), để mẹ thấy việc bị bỏ quên. */
    static final java.time.Duration OVERDUE = java.time.Duration.ofHours(24);

    private final SafetyWatch safety;
    private final ZaloInboundStore inbound;
    private final RefusalReviewService refusals;
    private final WarrantyService warranty;
    private final ReplyService replies;
    private final ComebackService comebacks;

    public InboxBoard(SafetyWatch safety, ZaloInboundStore inbound, RefusalReviewService refusals, WarrantyService warranty,
                      ReplyService replies, ComebackService comebacks) {
        this.safety = safety;
        this.inbound = inbound;
        this.refusals = refusals;
        this.warranty = warranty;
        this.replies = replies;
        this.comebacks = comebacks;
    }

    public Board load() {
        List<ReplyService.Row> handoffRows = replies.handoffs();
        Map<Long, ReplyService.Hint> hints = replies.hints(handoffRows.stream().map(ReplyService.Row::id).toList());
        // Gợi ý của Jev (nếu có) chỉ để xếp việc gấp lên đầu; không làm gì khác.
        List<ReplyService.Row> sorted = handoffRows.stream()
                .sorted(Comparator.comparingInt((ReplyService.Row r) -> hints.containsKey(r.id()) ? -hints.get(r.id()).level() : 0)
                        .thenComparing(Comparator.comparing(ReplyService.Row::createdAt).reversed()))
                .toList();
        return new Board(safety.open(), inbound.stuck(), refusals.held(), warranty.open(), sorted, hints, comebacks.tasks());
    }

    /** Các khách đang có việc, gấp trước, cùng mức thì việc mới hơn trước. */
    public List<Waiting> waiting(Board b) {
        return waiting(b, LocalDateTime.now(VN));
    }

    /** Như trên, với giờ Việt Nam hiện tại cho trước: việc cũ nhất của khách mở từ trước {@code now - 24 giờ} thì quá hạn. */
    List<Waiting> waiting(Board b, LocalDateTime now) {
        Map<Long, Acc> by = new LinkedHashMap<>();
        for (SafetyWatch.Alert a : b.safety()) {
            acc(by, a.customerId(), a.customerName()).add(new Tag("An toàn pin", "bad"), 0,
                    a.at().atZoneSameInstant(VN).toLocalDateTime(), null, a.accountId());
        }
        for (ZaloInboundStore.Stuck s : b.stuck()) {
            acc(by, s.customerId(), s.customerName()).add(new Tag(s.messages() + " tin chưa xử lý được", "warn"), 1, s.since(), null, s.accountId());
        }
        for (RefusalReviewService.Row r : b.held()) {
            acc(by, r.customerId(), r.customerName()).add(new Tag("Nghi từ chối", "bad"), 2, r.createdAt(), r.excerpt(), null);
        }
        for (WarrantyService.Row w : b.warranty()) {
            boolean urgent = "CAO".equals(w.urgency().name());
            acc(by, w.customerId(), w.customerName()).add(new Tag(urgent ? "Bảo hành gấp" : "Bảo hành, khiếu nại", urgent ? "bad" : "warn"),
                    urgent ? 2 : 3, w.updatedAt(), w.inbound() != null ? w.inbound() : w.summary(), null);
        }
        for (ReplyService.Row r : b.replies()) {
            ReplyService.Hint h = b.hints().get(r.id());
            int level = h == null ? 0 : h.level();
            acc(by, r.customerId(), r.customerName()).add(new Tag(r.reason().label(), level >= 2 ? "bad" : "warn"),
                    level >= 2 ? 2 : (level == 1 ? 3 : 4), r.createdAt(), r.inbound(), r.accountId());
        }
        for (ComebackService.Row r : b.comebacks()) {
            acc(by, r.customerId(), r.customerName()).add(new Tag("Khách quay lại", "info"), 4, r.createdAt(), r.excerpt(), null);
        }
        LocalDateTime cutoff = now.minus(OVERDUE);
        return by.values().stream().map(a -> a.toWaiting(cutoff))
                .sorted(Comparator.comparingInt(Waiting::rank)
                        .thenComparing(Waiting::at, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    private static Acc acc(Map<Long, Acc> by, long customerId, String name) {
        return by.computeIfAbsent(customerId, id -> new Acc(id, name));
    }

    /** Gom dần các việc của một khách. */
    private static final class Acc {
        private final long customerId;
        private final String name;
        private final List<Tag> tags = new ArrayList<>();
        private Long accountId;
        private LocalDateTime at;
        private LocalDateTime since;
        private String excerpt;
        private int excerptRank = Integer.MAX_VALUE;
        private LocalDateTime excerptAt;
        private int rank = Integer.MAX_VALUE;

        Acc(long customerId, String name) {
            this.customerId = customerId;
            this.name = name == null || name.isBlank() ? "Khách chưa có tên" : name;
        }

        Acc add(Tag tag, int rank, LocalDateTime at, String excerpt, Long accountId) {
            if (!tags.contains(tag)) {
                tags.add(tag);
            }
            this.rank = Math.min(this.rank, rank);
            if (at != null && (this.at == null || at.isAfter(this.at))) {
                this.at = at;
            }
            if (at != null && (this.since == null || at.isBefore(this.since))) {
                this.since = at;
            }
            // Đoạn tin hiện ở danh sách là của việc GẤP NHẤT (cùng mức thì việc mới hơn), để việc gấp không bị việc thường che mất.
            if (excerpt != null && !excerpt.isBlank()
                    && (this.excerpt == null || rank < excerptRank || (rank == excerptRank && at != null && (excerptAt == null || at.isAfter(excerptAt))))) {
                this.excerpt = excerpt;
                this.excerptRank = rank;
                this.excerptAt = at;
            }
            if (this.accountId == null && accountId != null) {
                this.accountId = accountId;
            }
            return this;
        }

        Waiting toWaiting(LocalDateTime cutoff) {
            boolean overdue = since != null && since.isBefore(cutoff);
            List<Tag> all = new ArrayList<>(tags);
            if (overdue) {
                all.add(new Tag("Quá 24 giờ", "bad"));
            }
            return new Waiting(customerId, name, accountId, at, List.copyOf(all), excerpt, rank, since, overdue);
        }
    }
}
