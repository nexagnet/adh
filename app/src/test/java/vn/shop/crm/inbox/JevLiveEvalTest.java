package vn.shop.crm.inbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import vn.shop.crm.ai.AiProperties;
import vn.shop.crm.ai.DeepSeekClient;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.JevClient;
import vn.shop.crm.ai.decision.JevProperties;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ĐO THẬT Jev trên bộ câu thử tiếng Việt (chỉ chạy khi có khóa; CI không có khóa nên bỏ qua). Ghi báo cáo vào {@code target/jev-eval.md}.
 * Gọi tối đa vài trăm lượt, tốn chưa tới một xu. Chạy:
 * <pre>APP_JEV_API_KEY=... [APP_JEV_MODEL=jev-1.14.0] [APP_AI_API_KEY=... APP_AI_MODEL=... để so với DeepSeek] ./mvnw -Dtest=JevLiveEvalTest test</pre>
 * Chỉ gửi các câu GIẢ trong bộ thử. Bản báo cáo là số đo thật của phiên bản được ghim: đổi phiên bản thì đo lại và chỉnh ngưỡng.
 */
@EnabledIfEnvironmentVariable(named = "APP_JEV_API_KEY", matches = ".+")
class JevLiveEvalTest {

    private static final double[] THRESHOLDS = {0.5, 0.7, 0.9, 0.95};

    @Test
    void doJevTrenBoCauThu() throws Exception {
        JevProperties props = new JevProperties(true, System.getenv("APP_JEV_API_KEY"), System.getenv().getOrDefault("APP_JEV_MODEL", ""),
                System.getenv().getOrDefault("APP_JEV_BASE_URL", ""), 1000, 15, "SHADOW", 0.9, 0.9);
        JevClient jev = new JevClient(props);
        List<JevEvalDataset.Row> rows = JevEvalDataset.load();
        List<InboundSecondReader.Reading> out = new ArrayList<>();
        int failed = 0;
        for (JevEvalDataset.Row r : rows) {
            try {
                out.add(InboundSecondReader.reading(jev.decide(InboundSecondReader.stateFor(RefusalClassifier.prepare(r.text())), InboundSecondReader.questions())));
            } catch (DecisionClient.DecisionUnavailableException e) {
                out.add(null);
                failed++;
            }
        }
        StringBuilder md = new StringBuilder("# Đo Jev trên bộ câu thử tiếng Việt\n\nMô hình: " + props.resolvedModel() + ", prompt "
                + InboundSecondReader.PROMPT_VERSION + ", " + rows.size() + " câu, " + failed + " lượt lỗi.\n\n");
        md.append("## Ý định (khớp nhãn người gán)\n\n").append(intentReport(rows, out, null)).append("\n");
        md.append("## Muốn ngừng nhận tin (xác suất so với ngưỡng)\n\n").append(binary(rows, out, "stop")).append("\n");
        md.append("## Nguy cơ an toàn\n\n").append(binary(rows, out, "safety")).append("\n");
        md.append("## Cần người thật\n\n").append(binary(rows, out, "human")).append("\n");
        md.append("## Riêng các câu có phủ định (có chữ không/thôi/đừng/chưa/khỏi)\n\n").append(negations(rows, out)).append("\n");

        String dsKey = System.getenv("APP_AI_API_KEY");
        String dsModel = System.getenv("APP_AI_MODEL");
        if (dsKey != null && !dsKey.isBlank() && dsModel != null && !dsModel.isBlank()) {
            RefusalClassifier ds = new RefusalClassifier(new vn.shop.crm.ai.AiGate(new DeepSeekClient(new AiProperties(true, dsKey, dsModel,
                    System.getenv().getOrDefault("APP_AI_BASE_URL", "https://api.deepseek.com"), 1000, 20, 300)),
                    new AiProperties(true, dsKey, dsModel, "https://api.deepseek.com", 1000, 20, 300), new vn.shop.crm.ai.AiUsage(null, null) {
                @Override
                public boolean tryAcquire(int limit) {
                    return true;
                }

                @Override
                public void recordFailure() {
                }
            }, java.time.Clock.systemUTC()));
            List<String> labels = new ArrayList<>();
            for (JevEvalDataset.Row r : rows) {
                RefusalClassifier.Verdict v = ds.classify(RefusalClassifier.prepare(r.text()));
                labels.add(v.outcome() == RefusalClassifier.Outcome.OK ? v.label().name() : "LOI");
            }
            md.append("## DeepSeek (").append(dsModel).append(") trên cùng bộ câu\n\n").append(intentReport(rows, null, labels)).append("\n");
            long dsMiss = 0;
            long jevMiss = 0;
            long both = 0;
            for (int i = 0; i < rows.size(); i++) {
                if (!rows.get(i).stop() || out.get(i) == null) {
                    continue;
                }
                boolean dsHit = labels.get(i).equals("TU_CHOI");
                boolean jevHit = out.get(i).stop() >= 0.9;
                if (!dsHit && jevHit) {
                    dsMiss++;
                }
                if (dsHit && !jevHit) {
                    jevMiss++;
                }
                if (!dsHit && !jevHit) {
                    both++;
                }
            }
            md.append("Câu từ chối thật: DeepSeek sót mà Jev (≥0,9) bắt được: ").append(dsMiss).append("; Jev sót mà DeepSeek bắt được: ").append(jevMiss)
                    .append("; cả hai sót: ").append(both).append(".\n");
        } else {
            md.append("(Chưa đặt APP_AI_API_KEY và APP_AI_MODEL nên không so với DeepSeek.)\n");
        }
        Path file = Path.of("target", "jev-eval.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, md.toString(), StandardCharsets.UTF_8);
        System.out.println(md);
        assertThat(failed).as("quá nhiều lượt lỗi").isLessThan(Math.max(3, rows.size() / 10));
    }

    private static String intentReport(List<JevEvalDataset.Row> rows, List<InboundSecondReader.Reading> jev, List<String> labels) {
        Map<String, int[]> per = new LinkedHashMap<>();
        int ok = 0;
        int n = 0;
        for (int i = 0; i < rows.size(); i++) {
            String got = labels != null ? labels.get(i) : jev.get(i) == null ? "LOI" : jev.get(i).intent();
            String want = rows.get(i).intent();
            int[] c = per.computeIfAbsent(want, k -> new int[2]);
            c[1]++;
            n++;
            if (got.equals(want)) {
                c[0]++;
                ok++;
            }
        }
        StringBuilder sb = new StringBuilder("Tổng khớp: " + ok + "/" + n + "\n\n| Nhãn | Đúng | Tổng |\n|---|---|---|\n");
        per.forEach((k, v) -> sb.append("| ").append(k).append(" | ").append(v[0]).append(" | ").append(v[1]).append(" |\n"));
        return sb.toString();
    }

    private static double score(InboundSecondReader.Reading r, String which) {
        return switch (which) {
            case "stop" -> r.stop();
            case "safety" -> r.safety();
            default -> r.human();
        };
    }

    private static Boolean truth(JevEvalDataset.Row r, String which) {
        return switch (which) {
            case "stop" -> r.stop();
            case "safety" -> r.safety();
            default -> r.human();
        };
    }

    private static String binary(List<JevEvalDataset.Row> rows, List<InboundSecondReader.Reading> out, String which) {
        StringBuilder sb = new StringBuilder("| Ngưỡng | Bắt đúng (recall) | Báo nhầm (false positive) | Số câu đúng thật | Số câu sai thật |\n|---|---|---|---|---|\n");
        for (double th : THRESHOLDS) {
            int tp = 0;
            int fn = 0;
            int fp = 0;
            int pos = 0;
            int neg = 0;
            for (int i = 0; i < rows.size(); i++) {
                Boolean t = truth(rows.get(i), which);
                if (t == null || out.get(i) == null) {
                    continue;
                }
                boolean hit = score(out.get(i), which) >= th;
                if (t) {
                    pos++;
                    if (hit) {
                        tp++;
                    } else {
                        fn++;
                    }
                } else {
                    neg++;
                    if (hit) {
                        fp++;
                    }
                }
            }
            sb.append(String.format("| %.2f | %d/%d | %d/%d | %d | %d |%n", th, tp, tp + fn, fp, neg, pos, neg));
        }
        return sb.toString();
    }

    private static String negations(List<JevEvalDataset.Row> rows, List<InboundSecondReader.Reading> out) {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("(?i)\\b(không|ko|k|thôi|đừng|chưa|khỏi)\\b");
        StringBuilder sb = new StringBuilder("| Câu | Nhãn ý định | Muốn ngừng thật | Jev: ý định | Jev: p(muốn ngừng) |\n|---|---|---|---|---|\n");
        int wrong = 0;
        int total = 0;
        for (int i = 0; i < rows.size(); i++) {
            JevEvalDataset.Row r = rows.get(i);
            if (!p.matcher(r.text()).find() || out.get(i) == null) {
                continue;
            }
            total++;
            boolean hit = out.get(i).stop() >= 0.5;
            if (hit != r.stop()) {
                wrong++;
                sb.append("| ").append(r.text()).append(" | ").append(r.intent()).append(" | ").append(r.stop()).append(" | ").append(out.get(i).intent())
                        .append(" | ").append(String.format("%.2f", out.get(i).stop())).append(" |\n");
            }
        }
        return "Sai ở ngưỡng 0,5: " + wrong + "/" + total + " câu có phủ định. Các câu sai:\n\n" + sb;
    }
}
