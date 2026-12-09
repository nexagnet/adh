package vn.shop.crm.inbox;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Bộ câu thử tiếng Việt (giả, có nhãn) để đo người đọc thứ hai: {@code src/test/resources/jev/cau-thu-tin-den.tsv}. */
final class JevEvalDataset {

    /** {@code human} là null khi nhãn là "-" (không chấm). */
    record Row(String text, String intent, boolean stop, Boolean human, boolean safety) {
    }

    private JevEvalDataset() {
    }

    static List<Row> load() {
        try (var in = JevEvalDataset.class.getResourceAsStream("/jev/cau-thu-tin-den.tsv")) {
            if (in == null) {
                throw new IllegalStateException("Thiếu cau-thu-tin-den.tsv");
            }
            List<Row> out = new ArrayList<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] c = line.split("\t", -1);
                if (c.length != 5) {
                    throw new IllegalStateException("Dòng sai khuôn: " + line);
                }
                out.add(new Row(c[0], c[1], "1".equals(c[2]), "-".equals(c[3]) ? null : "1".equals(c[3]), "1".equals(c[4])));
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
