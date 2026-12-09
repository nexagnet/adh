package vn.shop.crm.ai.decision;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Một câu hỏi có kiểu cho mô hình quyết định (Jev). Mô hình KHÔNG viết chữ: chỉ chọn một phương án cho trước
 * hoặc trả xác suất có/không, nên đầu ra luôn nằm trong tập phương án mà mã đã khai.
 */
public sealed interface Question {

    /** Tên phương án gửi đi: chữ không dấu, số, gạch dưới (an toàn cho khóa JSON và so khớp lại). */
    Pattern OPTION_KEY = Pattern.compile("[A-Za-z0-9_]{1,64}");
    /** Phương án "không rõ" luôn phải có ở câu chọn: câu không có đáp án đúng vẫn bị trả độ chắc cao nếu thiếu phương án này. */
    String UNSURE = "KHONG_RO";

    String instructions();

    /** Chọn MỘT trong các phương án; mỗi phương án có mô tả đầy đủ (nhãn trơn cho kết quả kém). Bắt buộc có {@link #UNSURE}. */
    record Choice(String instructions, Map<String, String> options) implements Question {
        public Choice {
            if (instructions == null || instructions.isBlank()) {
                throw new IllegalArgumentException("Câu hỏi thiếu nội dung");
            }
            if (options == null || options.size() < 2 || options.size() > 255) {
                throw new IllegalArgumentException("Câu chọn cần từ 2 đến 255 phương án");
            }
            Map<String, String> copy = new LinkedHashMap<>();
            options.forEach((k, v) -> {
                if (k == null || !OPTION_KEY.matcher(k).matches()) {
                    throw new IllegalArgumentException("Tên phương án không hợp lệ");
                }
                if (v == null || v.isBlank()) {
                    throw new IllegalArgumentException("Phương án " + k + " thiếu mô tả");
                }
                copy.put(k, v);
            });
            if (!copy.containsKey(UNSURE)) {
                throw new IllegalArgumentException("Câu chọn phải có phương án " + UNSURE);
            }
            options = java.util.Collections.unmodifiableMap(copy);
        }
    }

    /** Có/không với xác suất của "có". */
    record Noul(String instructions) implements Question {
        public Noul {
            if (instructions == null || instructions.isBlank()) {
                throw new IllegalArgumentException("Câu hỏi thiếu nội dung");
            }
        }
    }
}
