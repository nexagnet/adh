package vn.shop.crm.ai.decision;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.function.BiFunction;
import java.util.Map;

/**
 * Jev giả cho test tích hợp: dùng cùng với {@code @TestPropertySource(properties = JevTestConfig.ENABLE)} để {@link DecisionGate} bật,
 * rồi đặt {@link FakeDecisionClient#handler} cho từng test. Không bao giờ gọi mạng.
 */
@TestConfiguration
public class JevTestConfig {

    public static final String[] ENABLE = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0"};

    public static class FakeDecisionClient implements DecisionClient {
        /** Mặc định: câu nào cũng "không rõ" / xác suất 0. */
        public volatile BiFunction<String, Map<String, Question>, Map<String, Answer>> handler = DEFAULT;

        static final BiFunction<String, Map<String, Question>, Map<String, Answer>> DEFAULT = (state, qs) -> {
            Map<String, Answer> out = new java.util.LinkedHashMap<>();
            qs.forEach((k, q) -> out.put(k, q instanceof Question.Choice
                    ? new Answer.Choice(Question.UNSURE, 1, Map.of(Question.UNSURE, 1.0)) : new Answer.Noul(0)));
            return out;
        };

        /** Gọi đầu mỗi test: bộ trả lời bean dùng chung giữa các test cùng ngữ cảnh. */
        public void reset() {
            handler = DEFAULT;
            states.clear();
        }
        public final java.util.List<String> states = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

        @Override
        public Map<String, Answer> decide(String state, Map<String, Question> questions) {
            states.add(state);
            return handler.apply(state, questions);
        }
    }

    @Bean
    @Primary
    FakeDecisionClient fakeDecisionClient() {
        return new FakeDecisionClient();
    }
}
