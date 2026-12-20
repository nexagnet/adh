package vn.shop.crm.tiktok;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Khóa cứng (18/12/2026, chủ dự án): khách TikTok KHÔNG BAO GIỜ vào luồng mời Zalo hay chiến dịch. Quét mã nguồn:
 * (1) tên hai bảng khách TikTok chỉ xuất hiện trong gói {@code vn.shop.crm.tiktok} (và migration);
 * (2) chỉ {@code TikTokImportService} ngoài gói này được gọi dịch vụ khách TikTok;
 * (3) gói {@code tiktok} không dùng gửi tin, Zalo, mời, chiến dịch, trả lời AI, hay bảng khách J&amp;T.
 */
class TikTokBuyerIsolationTest {

    private static final Path MAIN = Path.of("src/main/java/vn/shop/crm");

    private static List<Path> javaFiles() throws IOException {
        try (Stream<Path> s = Files.walk(MAIN)) {
            return s.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    private static boolean inTikTokPackage(Path p) {
        return p.startsWith(MAIN.resolve("tiktok"));
    }

    @Test
    void bangKhachTikTokChiNamTrongGoiTikTok() throws IOException {
        for (Path p : javaFiles()) {
            if (inTikTokPackage(p)) {
                continue;
            }
            assertThat(Files.readString(p)).as("%s không được nhắc tới bảng khách TikTok", p)
                    .doesNotContain("tiktok_buyer");
        }
    }

    @Test
    void chiDonVaNhapTikTokDuocGoiDichVuKhachTikTok() throws IOException {
        for (Path p : javaFiles()) {
            if (inTikTokPackage(p) || p.getFileName().toString().equals("TikTokImportService.java")) {
                continue;
            }
            String src = Files.readString(p);
            assertThat(src).as("%s không được dùng gói tiktok", p).doesNotContain("vn.shop.crm.tiktok");
        }
    }

    @Test
    void goiTikTokKhongDungGuiTinMoiHayKhachJt() throws IOException {
        List<String> forbidden = List.of("vn.shop.crm.zalo", "vn.shop.crm.send", "vn.shop.crm.invite", "vn.shop.crm.inbox",
                "vn.shop.crm.bot", "vn.shop.crm.advisor", "vn.shop.crm.campaign", "ContactService", "ZaloLink", "SafeZaloLink",
                "FROM customer", "JOIN customer", "INTO customer", "UPDATE customer", "invitation");
        int checked = 0;
        for (Path p : javaFiles()) {
            if (!inTikTokPackage(p)) {
                continue;
            }
            checked++;
            String src = Files.readString(p);
            for (String f : forbidden) {
                // chú thích giải thích quy tắc được phép nhắc tên; chỉ cấm trong mã
                String code = stripComments(src);
                assertThat(code).as("%s không được dùng %s", p, f).doesNotContain(f);
            }
        }
        assertThat(checked).isGreaterThanOrEqualTo(3);
    }

    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//.*$", "");
    }
}
