package vn.shop.crm.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Máy chủ đặt CSP "style-src 'self'" nên trình duyệt bỏ qua mọi thuộc tính style="..." trong mẫu trang:
 * khoảng cách và độ rộng viết kiểu đó sẽ lặng lẽ mất. Mọi kiểu dáng phải nằm trong app.css.
 */
class NoInlineStyleTest {

    private static final Pattern INLINE_STYLE = Pattern.compile("\\sstyle\\s*=\\s*[\"']");

    @Test
    void mauTrangKhongDungStyleNoiTuyen() throws IOException {
        Path templates = Path.of("src", "main", "resources", "templates");
        List<String> offenders;
        try (Stream<Path> files = Files.walk(templates)) {
            offenders = files.filter(p -> p.toString().endsWith(".html"))
                    .filter(p -> INLINE_STYLE.matcher(read(p)).find())
                    .map(p -> templates.relativize(p).toString())
                    .sorted()
                    .toList();
        }
        assertThat(offenders)
                .as("Mẫu trang có style=\"...\" nội tuyến (CSP chặn): chuyển sang class trong app.css")
                .isEmpty();
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(p.toString(), e);
        }
    }
}
