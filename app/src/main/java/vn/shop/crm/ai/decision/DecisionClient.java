package vn.shop.crm.ai.decision;

import java.util.Map;

/**
 * Hỏi mô hình quyết định (Jev) nhiều câu cùng MỘT trạng thái. Chỉ nhận chữ ĐÃ CHE thông tin cá nhân.
 * Khác {@link vn.shop.crm.ai.AiClient} (chữ vào, chữ ra): ở đây câu hỏi có kiểu và đầu ra bị khóa vào tập phương án.
 */
public interface DecisionClient {

    /** Lỗi gọi (mạng, hết giờ, trả lời sai khuôn, bị từ chối). Thông điệp không bao giờ chứa khóa hay nội dung. */
    class DecisionUnavailableException extends RuntimeException {
        public DecisionUnavailableException(String message) {
            super(message);
        }
    }

    /**
     * @param state     chữ đã che; mọi câu hỏi nói về nội dung này
     * @param questions tên câu hỏi (chữ không dấu, số, gạch dưới) -> câu hỏi
     * @return đủ câu trả lời cho từng câu hỏi, đúng kiểu; không bao giờ null
     * @throws DecisionUnavailableException khi không có kết quả dùng được
     */
    Map<String, Answer> decide(String state, Map<String, Question> questions);
}
