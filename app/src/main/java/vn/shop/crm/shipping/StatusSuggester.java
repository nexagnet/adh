package vn.shop.crm.shipping;

import org.springframework.stereotype.Service;
import vn.shop.crm.ai.decision.Answer;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.Question;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Gợi ý nghĩa cho trạng thái giao hàng lạ của hãng bằng Jev. CHỈ GỢI Ý: người bấm xác nhận ở trang "Trạng thái đơn" mới lưu
 * ({@link StatusMappingService#assign}); không bao giờ tự áp dụng. Chỉ gửi chữ trạng thái của hãng và tên hãng, không có dữ liệu cá nhân.
 *
 * <p>Chặt hơn Jev: chỉ nhận phương án đủ chắc và không phải "không rõ"; "giao thành công" cần xác suất cao hơn VÀ phải có chữ chứng minh
 * giao xong, không được có chữ phủ định hay hoàn/hủy/lỗi (Jev đọc sát chữ, "giao không thành công" từng bị đọc là thành công). Quy tắc "chỉ
 * DELIVERED mới được tính là mua thành công" giữ nguyên.
 */
@Service
public class StatusSuggester {

    public record Suggestion(CanonicalStatus status, double probability) {
    }

    static final double MIN = 0.8;
    static final double MIN_DELIVERED = 0.9;
    /** Số trạng thái hỏi tối đa mỗi lần bấm (xếp theo số đơn nhiều nhất). */
    static final int MAX_ROWS = 40;
    private static final int MAX_TEXT = 200;
    private static final List<String> DELIVERED_PROOF = List.of("thanh cong", "da giao", "ky nhan", "ki nhan", "da nhan", "doi soat");
    private static final List<String> DELIVERED_BLOCK = List.of("khong", "that bai", "chua", "huy", "hoan", "tra lai", "tra hang", "loi", "tu choi",
            "khach hang tu", "van de", "tre", "thieu", "sai", "mat", "that lac", "hu hong");

    private static final Map<String, String> OPTIONS = new LinkedHashMap<>();

    static {
        OPTIONS.put(CanonicalStatus.CREATED.name(), "Đơn mới tạo hoặc đang chờ nhân viên tới lấy hàng, chưa rời nơi người gửi.");
        OPTIONS.put(CanonicalStatus.IN_TRANSIT.name(), "Hàng đã được lấy và đang trên đường: ở kho trung chuyển, đang vận chuyển hoặc đang giao tới người nhận (kể cả giao lại).");
        OPTIONS.put(CanonicalStatus.DELIVERED.name(), "Người nhận ĐÃ nhận hàng thành công (ký nhận, giao thành công).");
        OPTIONS.put(CanonicalStatus.CANCELLED.name(), "Đơn bị hủy trước khi giao đi.");
        OPTIONS.put(CanonicalStatus.RETURNING.name(), "Giao không được và hàng đang được chuyển trả về người gửi (đang hoàn).");
        OPTIONS.put(CanonicalStatus.RETURNED.name(), "Hàng đã trả về tới người gửi (đã hoàn xong).");
        OPTIONS.put(Question.UNSURE, "Không đủ thông tin, hoặc không thuộc loại nào ở trên (ví dụ chỉ là ghi chú, thanh toán, đối soát tiền).");
    }

    private final DecisionGate gate;

    public StatusSuggester(DecisionGate gate) {
        this.gate = gate;
    }

    /** Jev đã bật (chưa chắc còn lượt). */
    public boolean available() {
        return gate.enabled();
    }

    public static String key(Carrier carrier, String statusKey) {
        return carrier.name() + "|" + statusKey;
    }

    /** Gợi ý cho các trạng thái lạ; trạng thái nào Jev không chắc hoặc lỗi thì không có trong kết quả. Khóa theo {@link #key}. */
    public Map<String, Suggestion> suggest(List<StatusMappingService.UnmappedRow> rows) {
        List<StatusMappingService.UnmappedRow> todo = rows.stream().limit(MAX_ROWS).toList();
        Map<String, Suggestion> out = new LinkedHashMap<>();
        if (todo.isEmpty() || !gate.enabled()) {
            return out;
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, todo.size()));
        try {
            List<Future<Optional<Suggestion>>> futures = new ArrayList<>();
            for (var r : todo) {
                futures.add(pool.submit(() -> one(r.carrier(), r.sampleText())));
            }
            for (int i = 0; i < todo.size(); i++) {
                Optional<Suggestion> s;
                try {
                    s = futures.get(i).get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (java.util.concurrent.ExecutionException e) {
                    continue;
                }
                var r = todo.get(i);
                s.ifPresent(v -> out.put(key(r.carrier(), r.statusKey()), v));
            }
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    Optional<Suggestion> one(Carrier carrier, String rawText) {
        String text = rawText == null ? "" : vn.shop.crm.bot.PiiMasker.mask(rawText).strip();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        if (text.length() > MAX_TEXT) {
            text = text.substring(0, MAX_TEXT);
        }
        String state = "Hãng vận chuyển: " + carrier.label() + "\nTrạng thái đơn hàng ghi trên hệ thống của hãng: «" + text + "»";
        Question q = new Question.Choice("Trạng thái này cho biết đơn hàng đang ở bước nào?", OPTIONS);
        final String shown = text;
        return gate.decide(state, Map.of("nghia", q)).map(a -> a.get("nghia")).flatMap(a -> accept(shown, a));
    }

    /** Áp các chốt chặt hơn Jev lên câu trả lời. */
    static Optional<Suggestion> accept(String text, Answer answer) {
        if (!(answer instanceof Answer.Choice c)) {
            return Optional.empty();
        }
        Optional<String> picked = c.confident(MIN);
        if (picked.isEmpty()) {
            return Optional.empty();
        }
        CanonicalStatus status;
        try {
            status = CanonicalStatus.valueOf(picked.get());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (status == CanonicalStatus.UNKNOWN) {
            return Optional.empty();
        }
        if (status == CanonicalStatus.DELIVERED) {
            String key = StatusKey.of(text);
            String padded = " " + key + " ";
            boolean proof = DELIVERED_PROOF.stream().anyMatch(w -> padded.contains(" " + w + " "));
            boolean blocked = DELIVERED_BLOCK.stream().anyMatch(w -> padded.contains(" " + w + " "));
            if (c.probabilityOfChoice() < MIN_DELIVERED || !proof || blocked) {
                return Optional.empty();
            }
        }
        return Optional.of(new Suggestion(status, c.probabilityOfChoice()));
    }
}
