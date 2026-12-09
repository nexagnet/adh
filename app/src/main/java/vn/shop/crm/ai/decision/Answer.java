package vn.shop.crm.ai.decision;

import java.util.Map;
import java.util.Optional;

/** Câu trả lời đã kiểm khuôn của mô hình quyết định. */
public sealed interface Answer {

    /** @param choice phương án được chọn (luôn nằm trong tập đã hỏi); {@code probabilities} có thể trống */
    record Choice(String choice, double confidence, Map<String, Double> probabilities) implements Answer {
        public Choice {
            probabilities = probabilities == null ? Map.of() : Map.copyOf(probabilities);
        }

        /** Xác suất của phương án được chọn (0 nếu mô hình không trả bảng xác suất). */
        public double probabilityOfChoice() {
            return probabilities.getOrDefault(choice, confidence);
        }

        /**
         * Phương án được chọn CHỈ khi đủ chắc (từ {@code min}) và không phải "không rõ"; ngược lại rỗng.
         * Dùng xác suất của chính phương án đó, không dùng độ chắc tự khai.
         */
        public Optional<String> confident(double min) {
            if (Question.UNSURE.equals(choice) || probabilityOfChoice() < min) {
                return Optional.empty();
            }
            return Optional.of(choice);
        }
    }

    /** @param probability xác suất của "có", từ 0 đến 1 */
    record Noul(double probability) implements Answer {
    }
}
