package vn.shop.crm.ai.decision;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.Map;
import java.util.function.BiFunction;

/**
 * Jev giả cho test tích hợp: dùng cùng với {@code @TestPropertySource(properties = JevTestConfig.ENABLE)} để {@link DecisionGate} bật,
 * rồi đặt {@link FakeDecisionClient#handler} cho từng test. Không bao giờ gọi mạng.
 */
@TestConfiguration
public class JevTestConfig {

    public static final String[] ENABLE = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0", "app.jev.daily-limit=100000"};

    /** Nội dung câu hỏi (để test nhận ra từ khóa nào đang được hỏi). */
    public static String text(DecisionClient.Question q) {
        return switch (q) {
            case DecisionClient.Choice c -> c.instructions();
            case DecisionClient.Noul n -> n.instructions();
            case DecisionClient.Score s -> s.instructions();
        };
    }

    public static class FakeDecisionClient implements DecisionClient {
        /** Mặc định: câu nào cũng "không rõ" / xác suất 0. */
        public volatile BiFunction<String, Map<String, DecisionClient.Question>, Map<String, DecisionClient.Answer>> handler = DEFAULT;

        static final BiFunction<String, Map<String, DecisionClient.Question>, Map<String, DecisionClient.Answer>> DEFAULT = (state, qs) -> {
            Map<String, DecisionClient.Answer> out = new java.util.LinkedHashMap<>();
            qs.forEach((k, q) -> out.put(k, q instanceof DecisionClient.Choice
                    ? new DecisionClient.ChoiceAnswer(Decisions.UNSURE, 1, Map.of(Decisions.UNSURE, 1.0)) : new DecisionClient.NoulAnswer(0)));
            return out;
        };

        /** Gọi đầu mỗi test: bộ trả lời bean dùng chung giữa các test cùng ngữ cảnh. */
        public void reset() {
            handler = DEFAULT;
            states.clear();
        }
        public final java.util.List<String> states = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        @Override
        public Answers decide(String state, Map<String, Question> questions) {
            states.add(state);
            return new Answers(handler.apply(state, questions), "fake");
        }
    }

    @Bean
    @Primary
    FakeDecisionClient fakeDecisionClient() {
        return new FakeDecisionClient();
    }
}
