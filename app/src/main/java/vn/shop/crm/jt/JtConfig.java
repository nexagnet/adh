package vn.shop.crm.jt;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.shop.crm.common.PhoneNormalizer;
import vn.shop.crm.geo.AdminUnits;

import java.util.ArrayList;
import java.util.List;

/** Bật J&T mà thiếu khóa hay thông tin người gửi thì ứng dụng không khởi động (thất bại kín). */
@Configuration
@EnableConfigurationProperties(JtProperties.class)
public class JtConfig {

    @Bean
    JtGateway jtGateway(JtProperties props) {
        if (!props.enabled()) {
            return new JtGateway(null, props);
        }
        List<String> missing = missing(props);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Đã bật APP_JT_ENABLED nhưng thiếu hoặc sai: " + String.join(", ", missing));
        }
        return new JtGateway(new JtClient(props), props);
    }

    static List<String> missing(JtProperties p) {
        List<String> out = new ArrayList<>();
        if (p.apiAccount().isBlank()) {
            out.add("APP_JT_API_ACCOUNT");
        }
        if (p.privateKey().isBlank()) {
            out.add("APP_JT_PRIVATE_KEY");
        }
        if (p.customerCode().isBlank()) {
            out.add("APP_JT_CUSTOMER_CODE");
        }
        if (p.password().isBlank()) {
            out.add("APP_JT_PASSWORD");
        }
        if (p.senderName().isBlank()) {
            out.add("APP_JT_SENDER_NAME");
        }
        if (PhoneNormalizer.toE164(p.senderPhone()).isEmpty()) {
            out.add("APP_JT_SENDER_PHONE");
        }
        AdminUnits units = AdminUnits.standard();
        if (units.province(p.senderProvinceCode()).isEmpty()) {
            out.add("APP_JT_SENDER_PROVINCE_CODE");
        }
        if (units.ward(p.senderWardCode()).filter(w -> w.provinceCode().equals(p.senderProvinceCode())).isEmpty()) {
            out.add("APP_JT_SENDER_WARD_CODE");
        }
        if (p.senderAddress().isBlank()) {
            out.add("APP_JT_SENDER_ADDRESS");
        }
        if (!p.payType().equals("PP_PM") && !p.payType().equals("PP_CASH")) {
            out.add("APP_JT_PAY_TYPE (PP_PM hoặc PP_CASH)");
        }
        return out;
    }
}
