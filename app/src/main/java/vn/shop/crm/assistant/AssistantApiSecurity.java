package vn.shop.crm.assistant;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Chuỗi bảo mật riêng cho /api/ro: không phiên, không cookie, chỉ token. Cookie đăng nhập của admin không mở được API này và
 * token của trợ lý không mở được trang nào khác. CSRF tắt được vì không có gì dựa vào cookie.
 */
@Configuration
class AssistantApiSecurity {

    @Bean
    @Order(1)
    SecurityFilterChain assistantApiChain(HttpSecurity http, AssistantToken token) throws Exception {
        http.securityMatcher("/api/ro/**")
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Không đăng ký thành @Bean để bộ lọc không chạy ở các đường dẫn khác.
                .addFilterBefore(new AssistantApiFilter(token), UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole("ASSISTANT"));
        return http.build();
    }
}
