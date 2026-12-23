package vn.shop.crm.assistant;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Cửa vào của API chỉ đọc: tắt thì 404, khác GET thì 405, sai token thì 401, quá {@link #PER_MINUTE} lượt mỗi phút thì 429.
 * Mỗi lượt có token đúng được ghi một dòng log (đường dẫn và mã trả về), không ghi nội dung, tham số hay token.
 */
class AssistantApiFilter extends OncePerRequestFilter {

    static final int PER_MINUTE = 60;
    private static final Logger log = LoggerFactory.getLogger(AssistantApiFilter.class);

    private final AssistantToken token;
    private long minute;
    private int used;

    AssistantApiFilter(AssistantToken token) {
        this.token = token;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        if (!token.enabled()) {
            refuse(response, 404, "API cho trợ lý đang tắt.");
            return;
        }
        if (!"GET".equals(request.getMethod())) {
            response.setHeader("Allow", "GET");
            refuse(response, 405, "API này chỉ đọc, chỉ nhận GET.");
            return;
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ") || !token.matches(header.substring(7).trim())) {
            response.setHeader("WWW-Authenticate", "Bearer");
            refuse(response, 401, "Token sai, đã thu hồi hoặc hết hạn. Tạo token mới ở trang Trợ lý Claude trên PC của adh.");
            return;
        }
        if (!allow(System.currentTimeMillis() / 60_000)) {
            response.setHeader("Retry-After", "60");
            refuse(response, 429, "Gọi quá nhiều, đợi một phút rồi thử lại.");
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                "tro-ly-claude", null, AuthorityUtils.createAuthorityList("ROLE_ASSISTANT")));
        chain.doFilter(request, response);
        log.info("Trợ lý Claude đọc {} -> {}", request.getRequestURI().replaceAll("[^A-Za-z0-9/_-]", "?"), response.getStatus());
    }

    synchronized boolean allow(long now) {
        if (now != minute) {
            minute = now;
            used = 0;
        }
        return ++used <= PER_MINUTE;
    }

    private static void refuse(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"loi\":\"" + message + "\"}");
    }
}
