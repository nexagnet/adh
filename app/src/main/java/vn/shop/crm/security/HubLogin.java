package vn.shop.crm.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * Cho Hộp thư chung (nexagnet/hub) dùng tài khoản adh. Hub đưa trình duyệt tới {@link #TICKET_PATH}; ai đã đăng nhập adh thì được
 * cấp một vé 60 giây "hạn.chữ ký" rồi quay lại hub. Vé chỉ được gửi tới địa chỉ có trong APP_HUB_URLS và gắn với mã của đúng
 * trình duyệt đã xin; không kèm mật khẩu, tên hay dữ liệu khách. Chuỗi ký phải giống hệt AdhLogin.sign bên hub.
 */
@Controller
public class HubLogin {

    static final String TICKET_PATH = "/dang-nhap-hop-thu";
    /** Mục "Hộp thư chung" trên menu. */
    public static final String OPEN_PATH = "/hop-thu-chung";
    private static final long TICKET_SECONDS = 60;
    private static final int MIN_SECRET = 32;

    private final String secret;
    private final List<String> hubs;
    private final Clock clock;

    @Autowired
    public HubLogin(@Value("${app.hub.login-secret:}") String secret, @Value("${app.hub.urls:}") String urls) {
        this(secret, urls, Clock.systemUTC());
    }

    HubLogin(String secret, String urls, Clock clock) {
        this.secret = secret.trim();
        this.hubs = this.secret.length() < MIN_SECRET ? List.of()
                : Arrays.stream(urls.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        this.clock = clock;
    }

    public boolean enabled() {
        return !hubs.isEmpty();
    }

    /** Các địa chỉ hub, để CSP form-action cho phép trang đăng nhập chuyển tiếp sang hub. */
    String formTargets() {
        return hubs.isEmpty() ? "" : " " + String.join(" ", hubs);
    }

    @GetMapping(TICKET_PATH)
    public ResponseEntity<Void> ticket(@RequestParam(name = "hub", defaultValue = "") String hub,
                                       @RequestParam(name = "ma", defaultValue = "") String challenge) {
        if (!hubs.contains(hub) || !challenge.matches("[0-9a-f]{64}")) {
            return ResponseEntity.notFound().build();
        }
        String expires = String.valueOf(clock.instant().getEpochSecond() + TICKET_SECONDS);
        return to(hub + "/dang-nhap/ve?ve=" + expires + "." + sign(secret, hub, expires, challenge));
    }

    /** Mở hub ở cùng tên miền với địa chỉ adh đang dùng (adh.x.vn đi với hub.x.vn). */
    @GetMapping(OPEN_PATH)
    public ResponseEntity<Void> open(HttpServletRequest request) {
        if (hubs.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        String parent = parent(request.getServerName());
        Optional<String> same = hubs.stream().filter(h -> parent.equals(parent(URI.create(h).getHost()))).findFirst();
        return to(same.orElse(hubs.getFirst()) + "/hop-thu");
    }

    static String sign(String secret, String hub, String expires, String challenge) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(
                    ("hop-thu-v1\n" + hub + "\n" + expires + "\n" + challenge).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Không tạo được chữ ký", e);
        }
    }

    private static ResponseEntity<Void> to(String url) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(url)).build();
    }

    private static String parent(String host) {
        int dot = host == null ? -1 : host.indexOf('.');
        return dot < 0 ? "" : host.substring(dot + 1).toLowerCase();
    }
}
