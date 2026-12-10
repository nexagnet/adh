package vn.shop.crm.ai.decision;

import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Cách dùng Jev an toàn cho các việc GỢI Ý (nghĩa trạng thái, đơn đổi, tỉnh, cột file): câu chọn luôn có phương án "không rõ" và mô tả cho từng
 * phương án (câu không có đáp án đúng vẫn bị trả độ chắc cao nếu thiếu phương án này), và chỉ nhận phương án khi xác suất CỦA CHÍNH phương án đó đủ cao.
 */
public final class Decisions {

    /** Phương án "không rõ": nơi gọi phải coi như không có gợi ý. */
    public static final String UNSURE = "KHONG_RO";
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_]{1,64}");

    private Decisions() {
    }

    /** Câu chọn có sẵn phương án {@link #UNSURE}; tên phương án chỉ gồm chữ không dấu, số, gạch dưới; mỗi phương án phải có mô tả. */
    public static DecisionClient.Choice choice(String instructions, Map<String, String> options) {
        if (instructions == null || instructions.isBlank() || options == null || options.size() < 2) {
            throw new IllegalArgumentException("Câu chọn cần nội dung và ít nhất hai phương án");
        }
        if (!options.containsKey(UNSURE)) {
            throw new IllegalArgumentException("Câu chọn phải có phương án " + UNSURE);
        }
        options.forEach((k, v) -> {
            if (!KEY.matcher(k).matches() || v == null || v.isBlank()) {
                throw new IllegalArgumentException("Phương án " + k + " không hợp lệ hoặc thiếu mô tả");
            }
        });
        return new DecisionClient.Choice(instructions, options);
    }

    /** Xác suất của phương án được chọn (độ chắc tự khai nếu mô hình không trả bảng xác suất). */
    public static double probabilityOfChoice(DecisionClient.ChoiceAnswer a) {
        return a.probabilities().getOrDefault(a.choice(), a.confidence());
    }

    /** Phương án được chọn CHỈ khi đủ chắc (từ {@code min}) và không phải {@link #UNSURE}; ngược lại rỗng. */
    public static Optional<String> confident(DecisionClient.ChoiceAnswer a, double min) {
        if (UNSURE.equals(a.choice()) || probabilityOfChoice(a) < min) {
            return Optional.empty();
        }
        return Optional.of(a.choice());
    }
}
