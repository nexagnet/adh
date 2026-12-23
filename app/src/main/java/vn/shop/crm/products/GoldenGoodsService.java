package vn.shop.crm.products;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.bot.PiiMasker;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.customers.ExchangeRule;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * "Bộ tên hàng mẫu": các tên hàng thật do người xếp nhóm, dùng để chấm điểm nhà cung cấp AI và so với từ khóa. Khi bộ mẫu đủ
 * {@link #MIN_FOR_GATE} tên thì kết quả AI chỉ được có tác dụng nếu lần chấm còn hiệu lực cho thấy AI không kém từ khóa
 * ({@link #requireGoodEnough}). Sửa bộ mẫu, sửa "Thông tin hàng cho AI" hay đổi phiên bản mô hình thì điểm cũ hết hiệu lực.
 * AI chỉ nhận tên hàng đã che, như lần chạy phân loại; không bao giờ có dữ liệu khách.
 */
@Service
public class GoldenGoodsService {

    private static final Logger log = LoggerFactory.getLogger(GoldenGoodsService.class);

    /** Dưới số này thì điểm chưa đủ tin để chặn, hệ thống chạy như trước khi có bộ mẫu. */
    public static final int MIN_FOR_GATE = 20;
    /** Trần cỡ bộ mẫu: mỗi tên là một lượt Jev mỗi lần chấm. */
    static final int MAX_EXAMPLES = 300;
    static final int MAX_WRONG = 20;

    public record Example(String goods, Set<ProductGroup> groups, boolean exchange) {
    }

    public record Score(String provider, int total, int correct, int keywordCorrect, List<String> wrong, OffsetDateTime createdAt,
                        boolean current) {
        public int percent() {
            return total == 0 ? 0 : Math.round(correct * 100f / total);
        }

        public int keywordPercent() {
            return total == 0 ? 0 : Math.round(keywordCorrect * 100f / total);
        }

        public boolean goodEnough() {
            return correct >= keywordCorrect;
        }
    }

    public record Progress(boolean running, int done, int total, String note) {
    }

    private final JdbcClient jdbc;
    private final ProductClassifiers ai;
    private final ProductCatalog catalog;
    private final AtomicReference<Progress> progress = new AtomicReference<>(new Progress(false, 0, 0, null));
    private final ExecutorService runner = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "cham-diem-ten-hang");
        t.setDaemon(true);
        return t;
    });

    public GoldenGoodsService(JdbcClient jdbc, ProductClassifiers ai, ProductCatalog catalog) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.catalog = catalog;
    }

    @jakarta.annotation.PreDestroy
    void shutdown() {
        runner.shutdownNow();
    }

    public Progress progress() {
        return progress.get();
    }

    public List<Example> examples() {
        return jdbc.sql("SELECT goods, groups, exchange FROM goods_golden ORDER BY goods")
                .query((rs, i) -> new Example(rs.getString("goods"), groupsOf(rs.getArray("groups")), rs.getBoolean("exchange"))).list();
    }

    /** Tên hàng nhiều đơn nhất chưa có trong bộ mẫu, bỏ tên có vẻ chứa thông tin cá nhân. */
    public List<ProductGroupService.GoodsLine> candidates(int limit) {
        return jdbc.sql("""
                        SELECT s.goods AS g, count(*) AS n FROM shipment s
                        WHERE s.goods IS NOT NULL AND btrim(s.goods) <> '' AND NOT EXISTS (SELECT 1 FROM goods_golden x WHERE x.goods = s.goods)
                        GROUP BY s.goods ORDER BY n DESC, s.goods""")
                .query((rs, i) -> new ProductGroupService.GoodsLine(rs.getString("g"), rs.getLong("n"))).list().stream()
                .filter(g -> !PiiMasker.containsPii(g.goods())).limit(Math.max(1, limit)).toList();
    }

    public void save(String goods, Collection<ProductGroup> groups, boolean exchange, String by) {
        // giữ nguyên văn: khóa phải khớp đúng shipment.goods
        if (goods == null || goods.isBlank() || goods.length() > 500 || PiiMasker.containsPii(goods)) {
            throw new ImportException("Tên hàng trống, quá dài hoặc có số điện thoại, không đưa vào bộ mẫu được.");
        }
        if (groups == null || groups.isEmpty() || !ProductGroupService.ASSIGNABLE.containsAll(groups)) {
            throw new ImportException("Hãy chọn ít nhất một nhóm hàng.");
        }
        long others = jdbc.sql("SELECT count(*) FROM goods_golden WHERE goods <> :g").param("g", goods).query(Long.class).single();
        if (others >= MAX_EXAMPLES) {
            throw new ImportException("Bộ mẫu đã đủ " + MAX_EXAMPLES + " tên. Bỏ bớt tên cũ rồi thêm tên mới.");
        }
        jdbc.sql("""
                        INSERT INTO goods_golden (goods, groups, exchange, decided_by) VALUES (:g, CAST(:groups AS text[]), :ex, :by)
                        ON CONFLICT (goods) DO UPDATE SET groups = EXCLUDED.groups, exchange = EXCLUDED.exchange,
                            decided_by = EXCLUDED.decided_by, decided_at = now()""")
                .param("g", goods).param("groups", EnumSet.copyOf(groups).stream().map(Enum::name).toArray(String[]::new))
                .param("ex", exchange).param("by", by).update();
    }

    public void remove(String goods) {
        jdbc.sql("DELETE FROM goods_golden WHERE goods = :g").param("g", goods).update();
    }

    /** Lần chấm mới nhất của từng nhà cung cấp. */
    public List<Score> scores() {
        List<Example> examples = examples();
        return jdbc.sql("""
                        SELECT DISTINCT ON (provider) provider, fingerprint, total, correct, keyword_correct, wrong, created_at
                        FROM goods_golden_score ORDER BY provider, id DESC""")
                .query((rs, i) -> new Score(rs.getString("provider"), rs.getInt("total"), rs.getInt("correct"), rs.getInt("keyword_correct"),
                        List.of((String[]) rs.getArray("wrong").getArray()), rs.getObject("created_at", OffsetDateTime.class),
                        rs.getString("fingerprint").equals(fingerprint(examples, ai.get(rs.getString("provider"))))))
                .list();
    }

    /**
     * Chặn kết quả AI có tác dụng khi bộ mẫu đã đủ lớn mà AI chưa được chấm (hoặc điểm đã cũ), hay kém từ khóa. Bộ mẫu còn nhỏ thì cho qua.
     */
    public void requireGoodEnough(String provider) {
        long size = jdbc.sql("SELECT count(*) FROM goods_golden").query(Long.class).single();
        if (size < MIN_FOR_GATE) {
            return;
        }
        Score s = scores().stream().filter(x -> x.provider().equals(provider)).findFirst().orElse(null);
        if (s == null || !s.current()) {
            throw new ImportException("AI này chưa được chấm theo bộ tên hàng mẫu hiện tại. Bấm «Chấm điểm» ở mục Bộ tên hàng mẫu rồi làm lại.");
        }
        if (!s.goodEnough()) {
            throw new ImportException("AI đang xếp đúng " + s.correct() + "/" + s.total() + " tên mẫu, kém từ khóa (" + s.keywordCorrect() + "/"
                    + s.total() + "), nên chưa được dùng thật.");
        }
    }

    public synchronized void startScoring(String provider, String by) {
        var backend = ai.enabled(provider).orElseThrow(() -> new ImportException("Nhà cung cấp AI này đang tắt hoặc chưa có khóa."));
        if (progress.get().running()) {
            throw new ImportException("Đang chấm điểm, hãy chờ xong.");
        }
        List<Example> examples = examples();
        if (examples.isEmpty()) {
            throw new ImportException("Bộ mẫu chưa có tên hàng nào.");
        }
        progress.set(new Progress(true, 0, examples.size(), null));
        runner.execute(() -> {
            try {
                score(backend, examples, by);
            } catch (RuntimeException e) {
                log.warn("Chấm điểm tên hàng mẫu lỗi: {}", e.getClass().getSimpleName());
                progress.set(new Progress(false, 0, examples.size(), "Chấm điểm bị lỗi, chưa ghi điểm nào. Hãy thử lại."));
            }
        });
    }

    /** Thân lần chấm (đồng bộ). Chỉ ghi điểm khi hỏi xong cả bộ; tên AI không trả lời được tính là sai. */
    void score(ProductClassifierBackend backend, List<Example> examples, String by) {
        String mark = fingerprint(examples, backend);
        int correct = 0;
        int keywordCorrect = 0;
        List<String> wrong = new ArrayList<>();
        for (int from = 0; from < examples.size(); from += ProductAiClassifier.BATCH) {
            List<Example> chunk = examples.subList(from, Math.min(examples.size(), from + ProductAiClassifier.BATCH));
            List<ProductAiClassifier.Item> items = new ArrayList<>();
            for (int i = 0; i < chunk.size(); i++) {
                items.add(new ProductAiClassifier.Item(i + 1, PiiMasker.mask(chunk.get(i).goods()), null));
            }
            var result = backend.classify(items);
            if (result.isEmpty()) {
                progress.set(new Progress(false, from, examples.size(),
                        "AI dừng giữa chừng (hết lượt hôm nay hoặc lỗi kết nối), chưa ghi điểm nào. Hãy thử lại sau."));
                return;
            }
            Map<Long, ProductAiClassifier.Suggestion> byId = new HashMap<>();
            result.get().forEach(s -> byId.put(s.id(), s));
            for (int i = 0; i < chunk.size(); i++) {
                Example e = chunk.get(i);
                boolean keywordExchange = ExchangeRule.isExchange(e.goods(), null, null, null);
                if (ProductGroup.of(e.goods()).equals(e.groups()) && keywordExchange == e.exchange()) {
                    keywordCorrect++;
                }
                var s = byId.get(i + 1L);
                // DeepSeek không trả lời về đơn đổi: khi đó luật từ khóa quyết định, đúng như lúc dùng thật
                boolean exchange = s != null && s.exchange() != null ? s.exchange() : keywordExchange;
                if (s != null && s.groups().equals(e.groups()) && exchange == e.exchange()) {
                    correct++;
                } else if (wrong.size() < MAX_WRONG) {
                    wrong.add(e.goods() + ": đúng là " + label(e.groups(), e.exchange()) + ", AI "
                            + (s == null ? "không trả lời" : "xếp " + label(s.groups(), exchange)));
                }
            }
            progress.set(new Progress(true, from + chunk.size(), examples.size(), null));
        }
        jdbc.sql("""
                        INSERT INTO goods_golden_score (provider, fingerprint, total, correct, keyword_correct, wrong, created_by)
                        VALUES (:p, :f, :t, :c, :k, CAST(:w AS text[]), :by)""")
                .param("p", backend.name()).param("f", mark).param("t", examples.size()).param("c", correct).param("k", keywordCorrect)
                .param("w", wrong.toArray(new String[0])).param("by", by).update();
        progress.set(new Progress(false, examples.size(), examples.size(), "Đã chấm xong " + examples.size() + " tên hàng mẫu."));
    }

    private static String label(Set<ProductGroup> groups, boolean exchange) {
        return groups.stream().map(ProductGroup::label).collect(Collectors.joining(", ")) + (exchange ? ", đơn đổi" : "");
    }

    private String fingerprint(List<Example> examples, ProductClassifierBackend backend) {
        StringBuilder sb = new StringBuilder(backend.version()).append('\u0000').append(catalog.text());
        for (Example e : examples) {
            sb.append('\u0000').append(e.goods()).append('\u0000').append(e.groups()).append(e.exchange());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Set<ProductGroup> groupsOf(Array a) throws SQLException {
        EnumSet<ProductGroup> out = EnumSet.noneOf(ProductGroup.class);
        for (String s : (String[]) a.getArray()) {
            out.add(ProductGroup.valueOf(s));
        }
        return out;
    }
}
