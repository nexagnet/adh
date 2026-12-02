package vn.shop.crm.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.support.RequestContextUtils;
import vn.shop.crm.common.ImportException;

/** Hiển thị lỗi nghiệp vụ bằng tiếng Việt thay vì trang lỗi kỹ thuật. */
@ControllerAdvice
public class ErrorAdvice {

    private static final String ZALO_PAGE = "/zalo";
    private static final java.util.regex.Pattern ORDER_PATH = java.util.regex.Pattern.compile("/orders(?:/([0-9]{1,18})(?:/.*)?|/auto/.*)?");

    @ExceptionHandler(ImportException.class)
    public String importError(ImportException e, HttpServletRequest request, Model model, HttpServletResponse response) {
        String back = backPath(request);
        // Lỗi nhập liệu ở trang /zalo: quay lại ĐÚNG trang, tab và tài khoản đã mở, báo lỗi ngay trên trang đó (không bỏ người dùng ở trang lỗi chung).
        // Form gửi ngầm (ui.js, tiêu đề X-Adh-Fetch): trả lỗi 400 để trang hiện cửa sổ nhỏ, không chuyển trang.
        boolean silent = request.getHeader("X-Adh-Fetch") != null;
        if (!silent && "POST".equals(request.getMethod()) && back != null) {
            var flash = RequestContextUtils.getOutputFlashMap(request);
            String path = request.getRequestURI();
            if (path.startsWith("/zalo/deputy/")) {
                flash.put("deputyMsg", e.getMessage());
                flash.put("deputyStatus", "ERROR");
                String phone = request.getParameter("phone");
                if (phone != null && phone.length() <= 20) {
                    flash.put("deputyPhone", phone);
                }
                return "redirect:" + stripFragment(back) + "#pho-nhom";
            }
            flash.put("flashError", e.getMessage());
            return "redirect:" + stripFragment(back);
        }
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        model.addAttribute("message", e.getMessage());
        model.addAttribute("backPath", back);
        return "error-message";
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public String tooLarge(HttpServletRequest request, Model model, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        model.addAttribute("message", "File quá lớn (tối đa 10 MB).");
        model.addAttribute("backPath", backPath(request));
        return "error-message";
    }

    /**
     * Trang /zalo người dùng vừa làm việc, suy ra từ địa chỉ của form (trình duyệt không gửi Referer vì chính sách bảo mật), kèm tài khoản đang chọn.
     * Chỉ trả về cho các thao tác của trang /zalo; thao tác khác trả null để vẫn dùng trang lỗi chung.
     */
    static String backPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        // đơn bán và bảng giá: báo lỗi ngay trên trang đang làm
        var order = ORDER_PATH.matcher(uri);
        if (order.matches()) {
            return order.group(1) == null ? "/orders" : "/orders/" + order.group(1);
        }
        if (uri.equals("/products") || uri.startsWith("/products/")) {
            return "/products";
        }
        if (!uri.startsWith("/zalo/")) {
            return null;
        }
        String tab = ZALO_TABS.stream().filter(t -> t.test(uri)).findFirst().map(Zt::tab).orElse(null);
        if (tab == null) {
            return null;
        }
        String asked = request.getParameter("tab");
        if (asked != null && asked.matches("[a-z-]{1,20}") && !uri.startsWith("/zalo/deputy/")) {
            tab = asked;
        }
        String account = request.getParameter("account");
        String path = ZALO_PAGE + "?tab=" + tab;
        if (account != null && account.matches("[0-9]{1,6}")) {
            path += "&account=" + account;
        }
        return path;
    }

    private record Zt(java.util.function.Predicate<String> match, String tab) {
        boolean test(String uri) {
            return match.test(uri);
        }
    }

    private static Zt zt(String tab, String... prefixes) {
        return new Zt(uri -> java.util.Arrays.stream(prefixes).anyMatch(uri::startsWith), tab);
    }

    private static final java.util.List<Zt> ZALO_TABS = java.util.List.of(
            zt("nhom", "/zalo/deputy/", "/zalo/mode", "/zalo/group-mode", "/zalo/group-limits", "/zalo/group-welcome",
                    "/zalo/group-proposals/", "/zalo/invitations/", "/zalo/manual/"),
            zt("gioi-han", "/zalo/limits", "/zalo/messages/limits", "/zalo/messages/total-limit", "/zalo/messages/friend-"),
            zt("tinh-trang", "/zalo/messages/switch", "/zalo/stop", "/zalo/reopen", "/zalo/logout", "/zalo/login/start"),
            zt("cau-hinh", "/zalo/accounts/"));

    private static String stripFragment(String path) {
        int h = path.indexOf('#');
        return h < 0 ? path : path.substring(0, h);
    }
}
