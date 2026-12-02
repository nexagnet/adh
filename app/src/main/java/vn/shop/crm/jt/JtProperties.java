package vn.shop.crm.jt;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cấu hình API J&T Open Platform. MẶC ĐỊNH TẮT. Mọi khóa chỉ đi qua biến môi trường (APP_JT_*), không ghi vào repo, log hay trang quản trị.
 * {@code live=false} (mặc định) gọi môi trường THỬ của J&T; chỉ APP_JT_LIVE=true mới tạo đơn thật (không có nút trên web, cố ý).
 */
@ConfigurationProperties(prefix = "app.jt")
public record JtProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("false") boolean live,
        @DefaultValue("") String apiAccount,
        @DefaultValue("") String privateKey,
        @DefaultValue("") String customerCode,
        /* Mật khẩu API J&T cấp (bản gốc; mã băm theo công thức của J&T khi gửi). */
        @DefaultValue("") String password,
        /* Chỉ dùng cho test: phải là localhost. Để trống dùng máy chủ J&T theo {@code live}. */
        @DefaultValue("") String baseUrl,
        /* Người gửi (shop) in trên phiếu. */
        @DefaultValue("") String senderName,
        @DefaultValue("") String senderPhone,
        @DefaultValue("") String senderProvinceCode,
        @DefaultValue("") String senderWardCode,
        @DefaultValue("") String senderAddress,
        /* PP_PM (công nợ tháng) hoặc PP_CASH: shop trả cước, khách chỉ trả tiền hàng. */
        @DefaultValue("PP_PM") String payType,
        /* Cỡ phiếu in: A6, A5, A7, A4 hoặc K80. */
        @DefaultValue("A6") String labelSize,
        @DefaultValue("20") int timeoutSeconds) {

    public JtProperties {
        timeoutSeconds = Math.max(5, Math.min(timeoutSeconds, 60));
    }
}
