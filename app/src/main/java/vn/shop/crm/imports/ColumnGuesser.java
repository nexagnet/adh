package vn.shop.crm.imports;

import org.springframework.stereotype.Service;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.Decisions;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Đoán cột khi hãng đổi mẫu file và cách đoán bằng từ khóa ({@link FieldKey#guess}) bó tay. CHỈ dựa trên TIÊU ĐỀ CỘT: không bao giờ gửi
 * dòng dữ liệu nào (nên không có tên, số điện thoại, địa chỉ khách). Chỉ gợi ý, đánh dấu "AI đoán" ở màn chọn cột; người xác nhận ở bước
 * xem trước như mọi lần.
 *
 * <p>Chỉ chạy khi thiếu ít nhất một trường BẮT BUỘC mà từ khóa không tìm được (file bình thường không bao giờ gọi Jev). Chặt hơn Jev: chỉ nhận
 * xác suất từ {@link #MIN}, mỗi cột chỉ vào một trường, mỗi trường chỉ một cột, và cột của người gửi bị loại bằng luật chữ như cách cũ.
 */
@Service
public class ColumnGuesser {

    static final double MIN = 0.85;
    static final int MAX_HEADERS = 40;
    static final String OTHER = "KHAC";

    private final DecisionGate gate;

    public ColumnGuesser(DecisionGate gate) {
        this.gate = gate;
    }

    /**
     * @param headers tiêu đề các cột của file
     * @param already trường -> cột đã chọn được (từ khóa hoặc đã nhớ); trường nào chưa có và cột nào chưa dùng thì được thử đoán
     * @return các cặp trường -> cột do AI đoán thêm (không gồm {@code already}); rỗng nếu không cần hoặc Jev không chắc
     */
    public Map<FieldKey, String> guess(List<String> headers, Map<FieldKey, String> already) {
        Map<FieldKey, String> out = new EnumMap<>(FieldKey.class);
        boolean missingRequired = false;
        for (FieldKey f : FieldKey.values()) {
            if (f.required() && !already.containsKey(f)) {
                missingRequired = true;
            }
        }
        if (!missingRequired || !gate.enabled()) {
            return out;
        }
        List<String> free = headers.stream().filter(h -> !already.containsValue(h)).distinct().limit(MAX_HEADERS).toList();
        if (free.isEmpty()) {
            return out;
        }
        Set<FieldKey> missing = EnumSet.noneOf(FieldKey.class);
        for (FieldKey f : FieldKey.values()) {
            if (!already.containsKey(f)) {
                missing.add(f);
            }
        }
        Map<String, String> options = new LinkedHashMap<>();
        for (FieldKey f : missing) {
            options.put(f.name(), f.label() + (f.name().startsWith("RECEIVER") || f == FieldKey.ADMIN_AREA ? " (của người NHẬN hàng, không phải người gửi)" : ""));
        }
        options.put(OTHER, "Cột khác không cần lấy (người gửi, phí, cân nặng, tiền thu hộ, ghi chú...).");
        options.put(Decisions.UNSURE, "Không đủ thông tin để biết.");
        Map<String, DecisionClient.Question> qs = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < free.size(); i++) {
            keys.add("c" + i);
            qs.put("c" + i, Decisions.choice("Cột có tiêu đề «" + free.get(i) + "» chứa thông tin gì của đơn hàng?", options));
        }
        String state = "Đây là các tiêu đề cột của file danh sách đơn hàng do hãng vận chuyển (J&T Express hoặc Viettel Post) xuất, bằng tiếng Việt: "
                + String.join(" | ", headers.stream().limit(MAX_HEADERS * 2).toList());
        Optional<DecisionClient.Answers> answers = gate.ask(state, qs);
        if (answers.isEmpty()) {
            return out;
        }
        // mỗi trường lấy cột có xác suất cao nhất, mỗi cột chỉ một trường
        Map<FieldKey, Double> best = new EnumMap<>(FieldKey.class);
        for (int i = 0; i < free.size(); i++) {
            if (!(answers.get().byName().get(keys.get(i)) instanceof DecisionClient.ChoiceAnswer c)) {
                continue;
            }
            Optional<String> picked = Decisions.confident(c, MIN);
            if (picked.isEmpty() || OTHER.equals(picked.get())) {
                continue;
            }
            FieldKey field;
            try {
                field = FieldKey.valueOf(picked.get());
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (!missing.contains(field) || FieldKey.isSenderColumn(field, free.get(i))) {
                continue;
            }
            double p = Decisions.probabilityOfChoice(c);
            if (p > best.getOrDefault(field, 0.0)) {
                best.put(field, p);
                out.put(field, free.get(i));
            }
        }
        return out;
    }
}
