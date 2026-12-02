package vn.shop.crm.jt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;

/** Hai công thức ký của J&T (tài liệu open.jtexpress.vn). MD5 ở đây là yêu cầu của J&T, không dùng cho việc khác. */
final class JtSigner {

    /** Hằng số công khai J&T in trong tài liệu để ghép vào mật khẩu trước khi băm; không phải bí mật. */
    private static final String PASSWORD_SUFFIX = "jadada369t3";

    private JtSigner() {
    }

    /** Header {@code digest = base64(md5(bizContent + privateKey))}. */
    static String digest(String bizContent, String privateKey) {
        return Base64.getEncoder().encodeToString(md5(bizContent + privateKey));
    }

    /** Trường {@code password} trong bizContent: MD5 viết hoa của mật khẩu cộng hằng số của J&T. */
    static String passwordHash(String password) {
        return HexFormat.of().withUpperCase().formatHex(md5(password + PASSWORD_SUFFIX));
    }

    private static byte[] md5(String s) {
        try {
            return MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
