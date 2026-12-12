package vn.shop.crm.products;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.bot.PiiMasker;
import vn.shop.crm.common.ImportException;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Phân tích chi tiết tên hàng bố mẹ gõ theo "MẪU CHUẨN" và cho Jev xem ảnh từng mẫu. Chỉ để xem và lọc: không đổi nhóm hàng của khách.
 * Đi cho Jev: danh mục của shop, tên hàng (đã che), ảnh sản phẩm của shop. Không bao giờ có khách, vận đơn hay địa chỉ.
 */
@Service
public class GoodsAnalysisService {

    static final int MAX_NAMES = 3000;
    static final int MAX_IMAGE_BYTES = 4_000_000;
    static final String OTHER = "KHAC";
    static final double JEV_USD_PER_MTOK = 0.042;

    static final Map<String, String> KINDS = new LinkedHashMap<>();
    private static final Map<String, String> IMAGE_PARTS = new LinkedHashMap<>();

    static {
        KINDS.put("DUNG_MAU", "Mua đúng một mẫu trong danh mục");
        KINDS.put("DOI_HANG", "Đổi hàng hoặc đổi món (đổi pin, đổi áo...)");
        KINDS.put("THEM_BOT", "Một mẫu nhưng thêm hoặc bớt món (đơn tùy chỉnh)");
        KINDS.put("MUA_LE", "Mua lẻ một món (chỉ pin, chỉ quạt, chỉ sạc, chỉ áo...)");
        KINDS.put("KHONG_RO", "Không đủ thông tin để biết");
        IMAGE_PARTS.put("áo", "áo điều hòa");
        IMAGE_PARTS.put("pin", "pin (cục pin rời)");
        IMAGE_PARTS.put("quạt", "quạt gió gắn áo");
        IMAGE_PARTS.put("sạc", "củ sạc");
        IMAGE_PARTS.put("dây", "dây kết nối quạt");
    }

    public record Progress(boolean running, int done, int total, String note) {
    }

    public record ModelRow(String code, String name, List<String> parts, boolean hasImage, List<String> seen, String detail, Integer tokens,
                           String error) {
    }

    public record ClusterRow(String cluster, String name, long orders, long variants, String example, String model, Integer modelConf,
                             String kind, String facts, String added, String removed) {
    }

    private final JdbcClient jdbc;
    private final DecisionGate gate;
    private final ProductCatalog catalog;
    private final AtomicReference<Progress> progress = new AtomicReference<>(new Progress(false, 0, 0, null));
    private final ExecutorService runner = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "goods-analysis");
        t.setDaemon(true);
        return t;
    });

    public GoodsAnalysisService(JdbcClient jdbc, DecisionGate gate, ProductCatalog catalog) {
        this.jdbc = jdbc;
        this.gate = gate;
        this.catalog = catalog;
    }

    public Progress progress() {
        return progress.get();
    }

    public boolean jevEnabled() {
        return gate.enabled();
    }

    // ================= ảnh mẫu =================

    public void saveImage(String filename, byte[] data) {
        String code = filename == null ? "" : filename.replaceFirst("^.*[/\\\\]", "").split("[^A-Za-z0-9]", 2)[0].toUpperCase(Locale.ROOT);
        if (GoodsFacts.models(catalog.text()).stream().noneMatch(m -> m.code().equals(code))) {
            throw new ImportException("Tên file ảnh phải bắt đầu bằng mã mẫu có trong phần MẪU CHUẨN, ví dụ M01.jpg.");
        }
        String format = data.length > 3 && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8 ? "jpg"
                : data.length > 3 && (data[0] & 0xff) == 0x89 && data[1] == 'P' ? "png" : null;
        if (format == null || data.length > MAX_IMAGE_BYTES) {
            throw new ImportException("Ảnh " + code + " phải là JPG hoặc PNG, không quá 4 MB.");
        }
        jdbc.sql("""
                        INSERT INTO catalog_model_image (code, format, image) VALUES (:c, :f, :i)
                        ON CONFLICT (code) DO UPDATE SET format = EXCLUDED.format, image = EXCLUDED.image, parts = NULL, detail = NULL,
                            input_tokens = NULL, error = NULL, updated_at = now()""")
                .param("c", code).param("f", format).param("i", data).update();
    }

    public List<ModelRow> models() {
        Map<String, ModelRow> seen = new LinkedHashMap<>();
        jdbc.sql("SELECT code, parts, detail, input_tokens, error FROM catalog_model_image")
                .query((rs, i) -> new ModelRow(rs.getString("code"), "", List.of(), true, strings(rs.getArray("parts")), rs.getString("detail"),
                        (Integer) rs.getObject("input_tokens"), rs.getString("error")))
                .list().forEach(r -> seen.put(r.code(), r));
        return GoodsFacts.models(catalog.text()).stream().map(m -> {
            ModelRow r = seen.get(m.code());
            return r == null ? new ModelRow(m.code(), m.name(), m.parts(), false, List.of(), null, null, null)
                    : new ModelRow(m.code(), m.name(), m.parts(), true, r.seen(), r.detail(), r.tokens(), r.error());
        }).toList();
    }

    /** Tổng chi phí xem ảnh (đô la), theo số token Jev báo. */
    public double imageCostUsd() {
        return jdbc.sql("SELECT coalesce(sum(input_tokens), 0) FROM catalog_model_image").query(Long.class).single() * JEV_USD_PER_MTOK / 1_000_000;
    }

    /** Cho Jev xem tối đa {@code limit} ảnh chưa xem được (chạy nền). */
    public void startImageCheck(int limit) {
        List<String> codes = jdbc.sql("SELECT code FROM catalog_model_image WHERE parts IS NULL ORDER BY code LIMIT :n")
                .param("n", Math.max(1, limit)).query(String.class).list();
        start(codes.size(), () -> checkImages(codes));
    }

    void checkImages(List<String> codes) {
        int done = 0;
        for (String code : codes) {
            var st = gate.status();
            if (st.paused() || st.dailyLimit() - st.callsToday() <= JevProductClassifier.RESERVE) {
                finish(done, codes.size(), "Tạm dừng để chừa lượt Jev cho tin khách. Bấm xem ảnh lại sau để chạy tiếp.");
                return;
            }
            var row = jdbc.sql("SELECT format, image FROM catalog_model_image WHERE code = :c").param("c", code)
                    .query((rs, i) -> Map.entry(rs.getString("format"), rs.getBytes("image"))).single();
            String ref = "img-" + UUID.randomUUID();
            Map<String, DecisionClient.Question> questions = new LinkedHashMap<>();
            IMAGE_PARTS.forEach((part, words) -> questions.put(part,
                    new DecisionClient.Noul("Ảnh " + ref + " có " + words + " không?", null, null)));
            var reply = gate.askImage("Ảnh một sản phẩm của cửa hàng bán áo điều hòa: " + ref, questions,
                    new DecisionClient.Image(ref, row.getKey(), row.getValue()));
            if (reply.error() != null) {
                // báo lỗi rõ ra trang và dừng, không lặng lẽ bỏ ảnh
                jdbc.sql("UPDATE catalog_model_image SET error = :e, updated_at = now() WHERE code = :c")
                        .param("e", reply.error()).param("c", code).update();
                finish(done, codes.size(), "Dừng ở " + code + ": " + reply.error());
                return;
            }
            List<String> parts = new ArrayList<>();
            StringBuilder detail = new StringBuilder();
            IMAGE_PARTS.keySet().forEach(part -> {
                double p = reply.answers().noul(part).probability();
                if (p >= 0.5) {
                    parts.add(part);
                }
                detail.append(detail.isEmpty() ? "" : ", ").append(part).append(' ').append(Math.round(p * 100)).append('%');
            });
            jdbc.sql("""
                            UPDATE catalog_model_image SET parts = :p, detail = :d, input_tokens = :t, error = NULL, updated_at = now()
                            WHERE code = :c""")
                    .param("p", parts.toArray(new String[0])).param("d", detail.toString()).param("t", reply.inputTokens())
                    .param("c", code).update();
            progress.set(new Progress(true, ++done, codes.size(), null));
        }
        finish(done, codes.size(), "Đã xem " + done + " ảnh.");
    }

    // ================= phân tích tên hàng =================

    public void startAnalysis() {
        if (GoodsFacts.models(catalog.text()).isEmpty()) {
            throw new ImportException("Chưa có phần MẪU CHUẨN trong «Thông tin hàng cho AI».");
        }
        start(0, this::analyze);
    }

    void analyze() {
        List<Map.Entry<String, Integer>> names = jdbc.sql("""
                        SELECT s.goods AS g, count(*) AS n FROM shipment s
                        WHERE s.goods IS NOT NULL AND btrim(s.goods) <> '' AND NOT EXISTS (SELECT 1 FROM goods_detail d WHERE d.goods = s.goods)
                        GROUP BY s.goods ORDER BY n DESC, s.goods LIMIT :max""")
                .param("max", MAX_NAMES)
                .query((rs, i) -> Map.entry(rs.getString("g"), rs.getInt("n"))).list()
                .stream().filter(e -> !PiiMasker.containsPii(e.getKey())).toList();
        String info = catalog.text();
        Map<String, String> options = new LinkedHashMap<>();
        for (ModelRow m : models()) {
            List<String> parts = m.seen().isEmpty() ? m.parts() : m.seen();
            options.put(m.code(), m.name() + (parts.isEmpty() ? "" : " (gồm: " + String.join(", ", parts) + ")"));
        }
        options.put(OTHER, "Không giống mẫu nào trong danh mục, hoặc không đủ thông tin");
        int done = 0;
        progress.set(new Progress(true, 0, names.size(), null));
        for (var e : names) {
            var st = gate.status();
            if (st.paused() || st.dailyLimit() - st.callsToday() <= JevProductClassifier.RESERVE) {
                finish(done, names.size(), "Tạm dừng để chừa lượt Jev cho tin khách. Bấm phân tích lại sau để chạy tiếp.");
                return;
            }
            GoodsFacts f = GoodsFacts.parse(e.getKey());
            Map<String, DecisionClient.Question> questions = new LinkedHashMap<>();
            questions.put("model", new DecisionClient.Choice("Đơn này gần với mẫu chuẩn nào nhất?", options));
            questions.put("kind", new DecisionClient.Choice("Đơn này thuộc loại nào?", KINDS));
            Optional<DecisionClient.Answers> a = gate.ask("Danh mục hàng của cửa hàng:\n" + info
                    + "\n\nTên hàng cửa hàng gõ tay ở một đơn: " + PiiMasker.mask(e.getKey()), questions);
            if (a.isEmpty()) {
                finish(done, names.size(), "Jev không trả lời được. Bấm phân tích lại sau để chạy tiếp.");
                return;
            }
            var model = a.get().choice("model");
            var kind = a.get().choice("kind");
            jdbc.sql("""
                            INSERT INTO goods_detail (goods, shipments, cluster, model_code, model_conf, kind, kind_conf, qty, size_text, color,
                                volt, parts, without)
                            VALUES (:g, :n, :cl, :m, :mc, :k, :kc, :q, :s, :co, :v, :p, :w) ON CONFLICT (goods) DO NOTHING""")
                    .param("g", e.getKey()).param("n", e.getValue()).param("cl", f.cluster())
                    .param("m", model.choice()).param("mc", round(model.confidence()))
                    // chữ "đổi" là bằng chứng chắc hơn đoán của mô hình
                    .param("k", f.exchange() ? "DOI_HANG" : kind.choice()).param("kc", f.exchange() ? 1.0 : round(kind.confidence()))
                    .param("q", f.qty()).param("s", f.size()).param("co", f.color()).param("v", f.volt())
                    .param("p", f.parts().toArray(new String[0])).param("w", f.without().toArray(new String[0])).update();
            progress.set(new Progress(true, ++done, names.size(), null));
        }
        finish(done, names.size(), "Đã phân tích " + done + " tên hàng.");
    }

    public void clear() {
        if (progress.get().running()) {
            throw new ImportException("Đang chạy, hãy chờ xong rồi xóa.");
        }
        jdbc.sql("DELETE FROM goods_detail").update();
    }

    public void nameCluster(String cluster, String name, String by) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty()) {
            jdbc.sql("DELETE FROM goods_cluster_name WHERE cluster = :c").param("c", cluster).update();
            return;
        }
        if (n.length() > 120 || PiiMasker.containsPii(n)) {
            throw new ImportException("Tên cụm tối đa 120 ký tự và không chứa số điện thoại.");
        }
        jdbc.sql("""
                        INSERT INTO goods_cluster_name (cluster, name, named_by) VALUES (:c, :n, :by)
                        ON CONFLICT (cluster) DO UPDATE SET name = EXCLUDED.name, named_by = EXCLUDED.named_by, named_at = now()""")
                .param("c", cluster).param("n", n).param("by", by).update();
    }

    public List<ClusterRow> clusters(int limit) {
        Map<String, ModelRow> models = new LinkedHashMap<>();
        models().forEach(m -> models.put(m.code(), m));
        return jdbc.sql("""
                        SELECT d.cluster, n.name, sum(d.shipments) AS orders, count(*) AS variants,
                               (array_agg(d.goods ORDER BY d.shipments DESC, d.goods))[1] AS example,
                               mode() WITHIN GROUP (ORDER BY d.model_code) AS model_code, avg(d.model_conf) AS conf,
                               mode() WITHIN GROUP (ORDER BY d.kind) AS kind
                        FROM goods_detail d LEFT JOIN goods_cluster_name n ON n.cluster = d.cluster
                        GROUP BY d.cluster, n.name ORDER BY orders DESC, d.cluster LIMIT :n""")
                .param("n", limit)
                .query((rs, i) -> {
                    String code = rs.getString("model_code");
                    ModelRow m = models.get(code);
                    GoodsFacts f = GoodsFacts.parse(rs.getString("example"));
                    List<String> modelParts = m == null ? List.of() : m.seen().isEmpty() ? m.parts() : m.seen();
                    List<String> added = modelParts.isEmpty() ? List.of()
                            : f.parts().stream().filter(p -> !p.equals("phụ kiện") && !modelParts.contains(p)).toList();
                    List<String> removed = f.without().stream().filter(modelParts::contains).toList();
                    double conf = rs.getDouble("conf");
                    Integer percent = rs.wasNull() ? null : (int) Math.round(conf * 100);
                    String model = m != null ? m.name() : OTHER.equals(code) ? "Không giống mẫu nào" : code;
                    return new ClusterRow(rs.getString("cluster"), rs.getString("name"), rs.getLong("orders"), rs.getLong("variants"),
                            rs.getString("example"), model, percent, KINDS.getOrDefault(rs.getString("kind"), ""),
                            describe(f), String.join(", ", added), String.join(", ", removed));
                }).list();
    }

    private static String describe(GoodsFacts f) {
        List<String> out = new ArrayList<>();
        if (f.qty() != null) {
            out.add("SL " + f.qty());
        }
        if (f.size() != null) {
            out.add("cỡ " + f.size());
        }
        if (f.color() != null) {
            out.add(f.color());
        }
        if (f.volt() != null) {
            out.add("pin " + f.volt() + "V");
        }
        if (!f.parts().isEmpty()) {
            out.add("nhắc: " + String.join(", ", f.parts()));
        }
        return String.join(" · ", out);
    }

    private synchronized void start(int total, Runnable job) {
        if (!gate.enabled()) {
            throw new ImportException("Jev đang tắt hoặc chưa có khóa ở máy chủ.");
        }
        if (progress.get().running()) {
            throw new ImportException("Đang chạy một việc khác của Jev, hãy chờ xong.");
        }
        progress.set(new Progress(true, 0, total, null));
        runner.execute(() -> {
            try {
                job.run();
            } catch (RuntimeException e) {
                finish(progress.get().done(), progress.get().total(), "Lỗi: " + e.getClass().getSimpleName());
            }
        });
    }

    private void finish(int done, int total, String note) {
        progress.set(new Progress(false, done, total, note));
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static List<String> strings(Array a) throws SQLException {
        return a == null ? List.of() : List.of((String[]) a.getArray());
    }
}
