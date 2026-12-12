package vn.shop.crm.ai.decision;

import java.util.List;
import java.util.Map;

/**
 * Hỏi một mô hình "quyết định có cấu trúc" (Jev của TypeSafe AI): đưa MỘT đoạn chữ ĐÃ CHE thông tin cá nhân cùng vài câu hỏi có kiểu,
 * nhận lại xác suất cho từng câu. Mô hình này KHÔNG viết chữ: đầu ra bị khóa vào tập phương án cho trước, nên không thể bịa ra câu trả lời.
 * Tách riêng khỏi {@code AiClient} (nhận prompt chữ, trả chữ).
 */
public interface DecisionClient {

    /** Lỗi gọi (mạng, hết giờ, mã HTTP lạ, trả lời sai khuôn). Thông điệp không bao giờ chứa khóa hay nội dung khách. */
    class DecisionUnavailableException extends RuntimeException {
        public DecisionUnavailableException(String message) {
            super(message);
        }
    }

    sealed interface Question permits Choice, Noul, Score {
    }

    /** Chọn một trong các phương án; mỗi phương án PHẢI có mô tả (nhãn trơn cho kết quả tệ). Tối đa 255 phương án. */
    record Choice(String instructions, Map<String, String> options) implements Question {
        public Choice {
            options = Map.copyOf(new java.util.LinkedHashMap<>(options));
        }
    }

    /** Câu hỏi đúng/sai; trả về xác suất "đúng". */
    record Noul(String instructions, String whenTrue, String whenFalse) implements Question {
    }

    /** Chấm theo thang 0..(số mức - 1). */
    record Score(String instructions, List<String> levels) implements Question {
        public Score {
            levels = List.copyOf(levels);
        }
    }

    sealed interface Answer permits ChoiceAnswer, NoulAnswer, ScoreAnswer {
    }

    /** {@code probabilities} theo từng phương án (tổng xấp xỉ 1); {@code confidence} là độ chắc do mô hình báo. */
    record ChoiceAnswer(String choice, double confidence, Map<String, Double> probabilities) implements Answer {
    }

    record NoulAnswer(double probability) implements Answer {
    }

    /** {@code score} là giá trị kỳ vọng trên thang (có thể lẻ, ví dụ 0,59). */
    record ScoreAnswer(double score, double confidence) implements Answer {
    }

    /** Đáp án theo tên câu hỏi; luôn đủ mọi câu hỏi đã gửi, đúng kiểu. */
    record Answers(Map<String, Answer> byName, String model) {
        public ChoiceAnswer choice(String name) {
            return (ChoiceAnswer) byName.get(name);
        }

        public NoulAnswer noul(String name) {
            return (NoulAnswer) byName.get(name);
        }

        public ScoreAnswer score(String name) {
            return (ScoreAnswer) byName.get(name);
        }
    }

    /**
     * @param state     văn bản ĐÃ CHE (không tên, số điện thoại, địa chỉ, mã Zalo)
     * @param questions tên câu hỏi (do ta đặt) → câu hỏi
     * @throws DecisionUnavailableException khi không có đáp án dùng được
     */
    Answers decide(String state, Map<String, Question> questions);

    /** Một ảnh gửi kèm (chỉ ảnh sản phẩm của shop). {@code ref} xuất hiện trong {@code state} hoặc câu hỏi để mô hình biết ảnh nào. */
    record Image(String ref, String format, byte[] data) {
    }

    /** Đáp án kèm số token đầu vào Jev báo (để tính tiền ảnh). */
    record Seen(Answers answers, int inputTokens) {
    }

    /** Hỏi kèm ảnh. Tính năng ảnh của Jev còn thử nghiệm; bản không hỗ trợ thì báo lỗi, không lặng lẽ bỏ ảnh. */
    default Seen decideImage(String state, Map<String, Question> questions, Image image) {
        throw new DecisionUnavailableException("Bản Jev này chưa gửi được ảnh");
    }
}
