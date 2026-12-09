package vn.shop.crm.ai.decision;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Mặc định KHÔNG có Jev ({@link DecisionClient} luôn báo không dùng được). Chỉ khi bật cờ môi trường mới nối TypeSafe. */
@Configuration
@EnableConfigurationProperties(JevProperties.class)
public class JevConfig {

    @Bean
    DecisionClient decisionClient(JevProperties props) {
        if (!props.enabled()) {
            return (state, questions) -> {
                throw new DecisionClient.DecisionUnavailableException("Jev đang tắt");
            };
        }
        if (props.apiKey().isBlank() || !JevProperties.pinned(props.resolvedModel())) {
            // thất bại kín: bật Jev mà thiếu khóa hoặc không ghim phiên bản (jev-latest) thì không khởi động
            throw new IllegalStateException("Đã bật APP_JEV_ENABLED nhưng chưa đặt APP_JEV_API_KEY và APP_JEV_MODEL ghim phiên bản (ví dụ jev-1.14.0 hoặc typesafe/jev-1.14).");
        }
        return new JevClient(props);
    }
}
