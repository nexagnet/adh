package vn.shop.crm.products;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ProductGroup;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Trang "Nhóm hàng": gán nhóm hàng một lần cho mỗi sản phẩm (hoặc SKU) của TikTok, duyệt hay bỏ đề xuất của AI, và cho thấy những tên hàng
 * bố mẹ tự gõ đang rơi vào "Phụ kiện khác". Thứ tự ưu tiên khi phân loại: sản phẩm TikTok đã DUYỆT ({@link ProductGroupSql}), rồi từ khóa cũ
 * ({@link ProductGroup#of(String)}). Đề xuất của AI và gợi ý từ khóa chưa duyệt không đổi kết quả lọc khách.
 */
@Service
public class ProductGroupService {

    private static final Logger log = LoggerFactory.getLogger(ProductGroupService.class);

    /** Các nhóm gán được (nhóm "Chưa rõ" chỉ là tình trạng thiếu tên hàng, không gán). Hàng khác thêm 16/12/2026 (rà soát, việc 7). */
    public static final List<ProductGroup> ASSIGNABLE = List.of(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN, ProductGroup.PHU_KIEN_KHAC,
            ProductGroup.HANG_KHAC);
    /** Độ chắc tối thiểu để nút "Nhận các đề xuất AI chắc chắn" duyệt hàng loạt. */
    public static final double BULK_AI_MIN = 0.85;
    /** Số sản phẩm tối đa hiển thị một lần. */
    static final int LIST_LIMIT = 500;

    public record Row(String key, String sku, String name, String variation, long orders, long linkedOrders,
                      Set<ProductGroup> groups, Set<ProductGroup> keywordGuess, Set<ProductGroup> aiGroups,
                      Double aiConfidence, String aiProvider) {
        public boolean assigned() {
            return groups != null && !groups.isEmpty();
        }

        public boolean hasAi() {
            return aiGroups != null && !aiGroups.isEmpty();
        }
    }

    public record Overview(long products, long unassigned, long aiPending, long orders, long linkedOrders,
                           long classifiedShipments, long shipments) {
    }

    public record GoodsLine(String goods, long shipments) {
    }

    private final JdbcClient jdbc;
    private final ProductClassifiers ai;
    private final GoldenGoodsService golden;
    private final java.util.concurrent.ExecutorService runner = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nhom-hang-ai");
        t.setDaemon(true);
        return t;
    });
    private final java.util.concurrent.atomic.AtomicLong activeRun = new java.util.concurrent.atomic.AtomicLong(-1);

    private final org.springframework.context.ApplicationEventPublisher events;

    /** Kết quả AI cho tên hàng vừa có hoặc mất tác dụng: loại đơn (đơn đổi) đổi cách đếm lần mua nên khách cần được tính lại. */
    public record GoodsRulesChanged() {
    }

    public ProductGroupService(JdbcClient jdbc, ProductClassifiers ai, GoldenGoodsService golden) {
        this(jdbc, ai, golden, e -> { });
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProductGroupService(JdbcClient jdbc, ProductClassifiers ai, GoldenGoodsService golden,
                               org.springframework.context.ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.golden = golden;
        this.events = events;
    }

    @jakarta.annotation.PreDestroy
    void shutdown() {
        runner.shutdownNow();
    }

    /** Có ít nhất một nhà cung cấp AI đang bật. */
    public boolean aiEnabled() {
        return ai.anyEnabled();
    }

    /** Tên các nhà cung cấp AI đang bật, mặc định đứng đầu. */
    public List<String> providers() {
        return ai.enabledNames();
    }

    // ================= xem =================

    public Overview overview() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM tiktok_product) AS products,
                               (SELECT count(*) FROM tiktok_product WHERE groups IS NULL) AS unassigned,
                               (SELECT count(*) FROM tiktok_product WHERE groups IS NULL AND ai_groups IS NOT NULL) AS ai_pending,
                               (SELECT count(DISTINCT tracking_no) FROM tiktok_order_item) AS orders,
                               (SELECT count(DISTINCT i.tracking_no) FROM tiktok_order_item i
                                  JOIN shipment s ON s.tracking_no = i.tracking_no) AS linked,
                               (SELECT count(*) FROM shipment s WHERE %s) AS classified,
                               (SELECT count(*) FROM shipment) AS shipments"""
                        .formatted(ProductGroupSql.HAS_ASSIGNED))
                .query((rs, i) -> new Overview(rs.getLong("products"), rs.getLong("unassigned"), rs.getLong("ai_pending"),
                        rs.getLong("orders"), rs.getLong("linked"), rs.getLong("classified"), rs.getLong("shipments")))
                .single();
    }

    /** Sản phẩm TikTok: chưa gán trước, rồi theo số đơn đã nối được nhiều trước. */
    public List<Row> products(boolean onlyUnassigned) {
        return jdbc.sql("""
                        SELECT p.product_key, p.sku, p.product_name, p.variation, p.groups, p.ai_groups, p.ai_confidence, p.ai_provider,
                               (SELECT count(*) FROM tiktok_order_item i WHERE i.product_key = p.product_key) AS orders,
                               (SELECT count(*) FROM tiktok_order_item i JOIN shipment s ON s.tracking_no = i.tracking_no
                                 WHERE i.product_key = p.product_key) AS linked
                        FROM tiktok_product p
                        """ + (onlyUnassigned ? "WHERE p.groups IS NULL " : "")
                        + "ORDER BY (p.groups IS NULL) DESC, linked DESC, p.product_name LIMIT " + LIST_LIMIT)
                .query(ProductGroupService::mapRow).list();
    }

    private static Row mapRow(ResultSet rs, int i) throws SQLException {
        String name = rs.getString("product_name");
        String variation = rs.getString("variation");
        Set<ProductGroup> guess = ProductGroup.of(name + (variation == null ? "" : " " + variation));
        guess.remove(ProductGroup.CHUA_RO);
        java.math.BigDecimal conf = rs.getBigDecimal("ai_confidence");
        return new Row(rs.getString("product_key"), rs.getString("sku"), name, variation, rs.getLong("orders"),
                rs.getLong("linked"), groupsOf(rs.getArray("groups")), guess, groupsOf(rs.getArray("ai_groups")),
                conf == null ? null : conf.doubleValue(), rs.getString("ai_provider"));
    }

    private static Set<ProductGroup> groupsOf(Array a) throws SQLException {
        if (a == null) {
            return null;
        }
        EnumSet<ProductGroup> out = EnumSet.noneOf(ProductGroup.class);
        for (Object o : (Object[]) a.getArray()) {
            try {
                out.add(ProductGroup.valueOf(String.valueOf(o)));
            } catch (IllegalArgumentException ignored) {
                // tên lạ thì bỏ qua
            }
        }
        return out;
    }

    /**
     * Các tên hàng bố mẹ tự gõ đang bị xếp vào "Phụ kiện khác" (không có từ khóa áo hay pin) và chưa có nhóm duyệt từ TikTok,
     * nhiều đơn nhất trước. Để nhìn ra chữ viết tắt hoặc sai chính tả đang bị bỏ sót.
     */
    public List<GoodsLine> otherGoods(int limit) {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.sql("SELECT s.goods AS g, count(*) AS n FROM shipment s WHERE s.goods IS NOT NULL AND btrim(s.goods) <> '' AND NOT "
                        + ProductGroupSql.HAS_ASSIGNED + " AND NOT " + ProductGroupSql.HAS_RULE + " GROUP BY s.goods ORDER BY n DESC")
                .query((rs, i) -> Map.entry(rs.getString("g"), rs.getLong("n"))).list().forEach(e -> {
                    if (ProductGroup.of(e.getKey()).equals(EnumSet.of(ProductGroup.PHU_KIEN_KHAC))) {
                        counts.put(e.getKey(), e.getValue());
                    }
                });
        return counts.entrySet().stream().limit(Math.max(1, limit)).map(e -> new GoodsLine(e.getKey(), e.getValue())).toList();
    }

    /** Số vận đơn đang xếp "Phụ kiện khác" theo từ khóa và số vận đơn chưa có tên hàng, để theo dõi. */
    public long shipmentsWithoutGoods() {
        return jdbc.sql("SELECT count(*) FROM shipment s WHERE " + ProductGroupSql.UNKNOWN).query(Long.class).single();
    }

    // ================= gán và duyệt =================

    @Transactional
    public void assign(String key, Collection<ProductGroup> groups, String by) {
        List<String> names = validated(groups);
        int n = jdbc.sql("""
                        UPDATE tiktok_product SET groups = CAST(:g AS text[]), decided_by = :by, decided_at = now()
                        WHERE product_key = :k""")
                .param("g", names.toArray(new String[0])).param("by", by).param("k", key).update();
        if (n == 0) {
            throw new ImportException("Không tìm thấy sản phẩm.");
        }
    }

    /** Bỏ gán: vận đơn của sản phẩm này quay về phân loại theo từ khóa. */
    @Transactional
    public void unassign(String key) {
        jdbc.sql("UPDATE tiktok_product SET groups = NULL, decided_by = NULL, decided_at = NULL WHERE product_key = :k")
                .param("k", key).update();
    }

    /** Duyệt đề xuất AI của một sản phẩm chưa gán. */
    @Transactional
    public boolean acceptAi(String key, String by) {
        return jdbc.sql("""
                        UPDATE tiktok_product SET groups = ai_groups, decided_by = :by, decided_at = now()
                        WHERE product_key = :k AND groups IS NULL AND ai_groups IS NOT NULL""")
                .param("by", by + " (đề xuất AI)").param("k", key).update() > 0;
    }

    /** Duyệt hàng loạt các đề xuất AI từ {@link #BULK_AI_MIN}; sản phẩm đã gán tay không bị đổi. */
    @Transactional
    public int acceptConfidentAi(String by) {
        return jdbc.sql("""
                        UPDATE tiktok_product SET groups = ai_groups, decided_by = :by, decided_at = now()
                        WHERE groups IS NULL AND ai_groups IS NOT NULL AND ai_confidence >= :min""")
                .param("by", by + " (đề xuất AI)").param("min", BULK_AI_MIN).update();
    }

    /** Bỏ đề xuất AI của một sản phẩm. */
    @Transactional
    public void dismissAi(String key) {
        jdbc.sql("UPDATE tiktok_product SET ai_groups = NULL, ai_confidence = NULL, ai_at = NULL, ai_provider = NULL WHERE product_key = :k")
                .param("k", key).update();
    }

    /**
     * Duyệt hàng loạt gợi ý từ khóa, chỉ cho sản phẩm mà từ khóa nhận ra áo điều hòa hoặc pin (nhóm cụ thể). Sản phẩm bị xếp "Phụ kiện
     * khác" chỉ vì không có từ khóa thì để người xem, vì đó đúng là chỗ từ khóa hay sai.
     */
    @Transactional
    public int acceptKeywordGuesses(String by) {
        int done = 0;
        for (Row r : products(true)) {
            Set<ProductGroup> g = r.keywordGuess();
            if (g.contains(ProductGroup.AO_DIEU_HOA) || g.contains(ProductGroup.PIN)) {
                assign(r.key(), g, by + " (gợi ý từ khóa)");
                done++;
            }
        }
        return done;
    }

    private static List<String> validated(Collection<ProductGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            throw new ImportException("Hãy chọn ít nhất một nhóm hàng.");
        }
        List<String> names = new ArrayList<>();
        for (ProductGroup g : EnumSet.copyOf(groups)) {
            if (!ASSIGNABLE.contains(g)) {
                throw new ImportException("Nhóm hàng không hợp lệ.");
            }
            names.add(g.name());
        }
        return names;
    }

    // ================= AI =================

    public record AiRun(boolean aiOn, int asked, int suggested, boolean stoppedEarly) {
    }

    /**
     * Hỏi AI cho các sản phẩm chưa gán và chưa có đề xuất, theo lô, tối đa {@code maxBatches} lô mỗi lần bấm. Lưu thành đề xuất chờ duyệt.
     * Dừng sớm nếu AI không trả lời (tắt, hết trần ngày hoặc đang nghỉ do lỗi).
     */
    public AiRun askAi(String provider, int maxBatches) {
        var backend = ai.enabled(provider).orElse(null);
        if (backend == null) {
            return new AiRun(false, 0, 0, false);
        }
        int asked = 0;
        int suggested = 0;
        for (int b = 0; b < maxBatches; b++) {
            record Pending(String key, String name, String variation) {
            }
            List<Pending> batch = jdbc.sql("""
                            SELECT product_key, product_name, variation FROM tiktok_product
                            WHERE groups IS NULL AND ai_groups IS NULL AND ai_at IS NULL
                            ORDER BY product_key LIMIT :n""")
                    .param("n", ProductAiClassifier.BATCH)
                    .query((rs, i) -> new Pending(rs.getString("product_key"), rs.getString("product_name"),
                            rs.getString("variation")))
                    .list();
            if (batch.isEmpty()) {
                return new AiRun(true, asked, suggested, false);
            }
            // id tạm 1..n trong lô: khóa sản phẩm có thể là SKU của shop nên không đưa cho AI
            List<String> keys = new ArrayList<>();
            List<ProductAiClassifier.Item> toAsk = new ArrayList<>();
            for (Pending p : batch) {
                keys.add(p.key());
                toAsk.add(new ProductAiClassifier.Item(keys.size(), p.name(), p.variation()));
            }
            var result = backend.classify(toAsk);
            if (result.isEmpty()) {
                return new AiRun(true, asked, suggested, true);
            }
            asked += toAsk.size();
            if (result.get().isEmpty()) {
                // dùng chung cho mọi nhà cung cấp (DeepSeek, Jev): lô có hỏi mà không ra đề xuất nào. Nội dung câu trả lời (nếu có) đã được log ở bộ đọc.
                log.warn("Nhờ AI đề xuất nhóm hàng: nhà cung cấp {} trả 0 đề xuất cho lô {} sản phẩm; các sản phẩm này bị đánh dấu đã hỏi "
                        + "(dùng nút «Hỏi lại ... sản phẩm AI chưa trả lời được» ở trang Nhóm hàng để hỏi lại).", backend.name(), toAsk.size());
            }
            Set<Long> answered = new java.util.HashSet<>();
            for (ProductAiClassifier.Suggestion s : result.get()) {
                answered.add(s.id());
                jdbc.sql("""
                                UPDATE tiktok_product SET ai_groups = CAST(:g AS text[]), ai_confidence = :c, ai_at = now(),
                                    ai_provider = :provider
                                WHERE product_key = :k AND groups IS NULL""")
                        .param("provider", backend.name())
                        .param("g", s.groups().stream().map(Enum::name).toArray(String[]::new))
                        .param("c", Math.round(s.confidence() * 100) / 100.0).param("k", keys.get((int) s.id() - 1)).update();
                suggested++;
            }
            // mục AI không trả lời đúng khuôn: đánh dấu đã hỏi để không hỏi lặp mãi trong một lần bấm (bấm lại sau vẫn thử lại được)
            for (int i = 0; i < keys.size(); i++) {
                if (!answered.contains((long) i + 1)) {
                    jdbc.sql("UPDATE tiktok_product SET ai_at = now() WHERE product_key = :k AND ai_groups IS NULL")
                            .param("k", keys.get(i)).update();
                }
            }
        }
        return new AiRun(true, asked, suggested, false);
    }

    /** Số sản phẩm đã bị đánh dấu "đã hỏi AI" mà vẫn chưa có đề xuất và chưa gán nhóm (hỏi lại được bằng {@link #resetAiMisses()}). */
    public long aiMisses() {
        return jdbc.sql("SELECT count(*) FROM tiktok_product WHERE groups IS NULL AND ai_groups IS NULL AND ai_at IS NOT NULL")
                .query(Long.class).single();
    }

    /** Cho phép hỏi lại AI những sản phẩm AI đã hỏi mà không có đề xuất đúng khuôn. */
    @Transactional
    public int resetAiMisses() {
        return jdbc.sql("UPDATE tiktok_product SET ai_at = NULL WHERE groups IS NULL AND ai_groups IS NULL AND ai_at IS NOT NULL")
                .update();
    }

    // ================= chạy một lần cho toàn bộ tên hàng bố mẹ gõ =================

    /** Độ chắc tối thiểu để kết quả của lần chạy một lần có tác dụng ngay. */
    public static final double RUN_MIN_CONFIDENCE = 0.85;
    /** Trần số tên hàng duy nhất mỗi lần chạy (đủ rộng; vượt thì chạy thêm lần nữa). */
    static final int RUN_MAX_GOODS = 3000;

    public record GoodsPreview(long distinctGoods, long shipments, List<GoodsLine> sample) {
    }

    public record RunRow(long id, String provider, String status, int total, int processed, int applied, int skipped,
                         double minConfidence, String createdBy, java.time.OffsetDateTime createdAt, boolean shadow) {
        public boolean running() {
            return "RUNNING".equals(status);
        }

        /** Lần chạy xem trước đã xong: bật dùng thật được. */
        public boolean activatable() {
            return shadow && "DONE".equals(status);
        }

        public boolean undoable() {
            return "DONE".equals(status) || "FAILED".equals(status);
        }
    }

    /**
     * Một kết quả AI chưa có tác dụng, chờ người duyệt: dưới ngưỡng chắc, hoặc (lần chạy xem trước, hay khi AI thấy đơn đổi mà từ khóa không)
     * AI và từ khóa lệch nhau. {@code exchange}/{@code keywordExchange}: AI và từ khóa có coi là đơn đổi, gửi bù, trả hàng không.
     */
    public record LowConfidence(String goods, Set<ProductGroup> groups, double confidence, long shipments, Set<ProductGroup> keywordGroups,
                                Boolean exchange, Boolean keywordExchange, Boolean agrees) {
        public LowConfidence(String goods, Set<ProductGroup> groups, double confidence, long shipments) {
            this(goods, groups, confidence, shipments, null, null, null, null);
        }

        public boolean disagrees() {
            return Boolean.FALSE.equals(agrees);
        }
    }

    private static final String PENDING_GOODS = "SELECT s.goods AS g, count(*) AS n FROM shipment s WHERE s.goods IS NOT NULL "
            + "AND btrim(s.goods) <> '' AND NOT " + ProductGroupSql.HAS_ASSIGNED
            + " AND NOT EXISTS (SELECT 1 FROM goods_ai_rule r WHERE r.goods = s.goods) GROUP BY s.goods ORDER BY n DESC, s.goods";

    /** Xem trước lần chạy: bao nhiêu tên hàng duy nhất (chưa có nhóm từ TikTok hay từ AI) sẽ đi hỏi AI, và vài ví dụ. Chưa gửi gì. */
    public GoodsPreview goodsPreview() {
        List<GoodsLine> all = pendingGoods(Integer.MAX_VALUE);
        return new GoodsPreview(all.size(), all.stream().mapToLong(GoodsLine::shipments).sum(), all.stream().limit(15).toList());
    }

    /**
     * Tên hàng chưa có nhóm, trừ tên có vẻ chứa số điện thoại hay thông tin cá nhân (bố mẹ lỡ gõ vào): những tên đó
     * không đi cho AI và không được lưu vào bảng kết quả (bảng này không xóa theo khách), cứ dùng từ khóa cũ.
     */
    private List<GoodsLine> pendingGoods(int limit) {
        List<GoodsLine> out = new ArrayList<>();
        for (GoodsLine g : jdbc.sql(PENDING_GOODS).query((rs, i) -> new GoodsLine(rs.getString("g"), rs.getLong("n"))).list()) {
            if (vn.shop.crm.bot.PiiMasker.containsPii(g.goods())) {
                continue;
            }
            out.add(g);
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    public List<RunRow> goodsRuns() {
        // lần chạy ghi RUNNING mà không còn tiến trình nào chạy nó (máy chủ khởi động lại giữa chừng): đánh dấu lỗi
        jdbc.sql("UPDATE goods_ai_run SET status = 'FAILED', finished_at = now() WHERE status = 'RUNNING' AND id <> :a")
                .param("a", activeRun.get()).update();
        return jdbc.sql("""
                        SELECT id, provider, status, total, processed, applied, skipped, min_confidence, created_by, created_at, shadow
                        FROM goods_ai_run ORDER BY id DESC LIMIT 10""")
                .query((rs, i) -> new RunRow(rs.getLong("id"), rs.getString("provider"), rs.getString("status"),
                        rs.getInt("total"), rs.getInt("processed"), rs.getInt("applied"), rs.getInt("skipped"),
                        rs.getBigDecimal("min_confidence").doubleValue(), rs.getString("created_by"),
                        rs.getObject("created_at", java.time.OffsetDateTime.class), rs.getBoolean("shadow")))
                .list();
    }

    /** Kết quả AI dưới ngưỡng chắc (chưa có tác dụng), để người xem và duyệt tay. */
    public List<LowConfidence> lowConfidence(int limit) {
        return jdbc.sql("""
                        SELECT r.goods, r.groups, r.confidence, r.keyword_groups, r.exchange, r.keyword_exchange, r.agrees,
                               (SELECT count(*) FROM shipment s WHERE s.goods = r.goods) AS n
                        FROM goods_ai_rule r JOIN goods_ai_run g ON g.id = r.run_id AND g.status <> 'UNDONE'
                        WHERE NOT r.applied AND (NOT g.shadow OR r.agrees IS NOT TRUE)
                        ORDER BY (r.agrees IS NOT FALSE), n DESC, r.goods LIMIT :n""")
                .param("n", Math.max(1, limit))
                .query((rs, i) -> new LowConfidence(rs.getString("goods"), groupsOf(rs.getArray("groups")),
                        rs.getBigDecimal("confidence").doubleValue(), rs.getLong("n"),
                        rs.getArray("keyword_groups") == null ? null : groupsOf(rs.getArray("keyword_groups")),
                        (Boolean) rs.getObject("exchange"), (Boolean) rs.getObject("keyword_exchange"), (Boolean) rs.getObject("agrees")))
                .list();
    }

    /**
     * Bắt đầu lần chạy một lần ở nền: hỏi AI từng lô tên hàng duy nhất, ghi kết quả (từ độ chắc {@link #RUN_MIN_CONFIDENCE} thì có tác dụng ngay,
     * dưới thì chờ duyệt tay). Hoàn tác được ({@link #undoGoodsRun}). Trả mã lần chạy.
     */
    public long startGoodsRun(String provider, String by) {
        return startGoodsRun(provider, by, false);
    }

    /**
     * Như trên; {@code shadow} = chạy XEM TRƯỚC (rà soát 15/12/2026, việc 8): ghi kết quả và so với từ khóa nhưng chưa áp dụng tên nào. Người dùng
     * duyệt từng tên AI và từ khóa lệch nhau, rồi bấm "Bật dùng thật" ({@link #activateGoodsRun}) cho các tên khớp.
     */
    public long startGoodsRun(String provider, String by, boolean shadow) {
        var backend = ai.enabled(provider).orElseThrow(() -> new ImportException("Nhà cung cấp AI này đang tắt hoặc chưa có khóa."));
        if (!shadow) {
            golden.requireGoodEnough(backend.name());
        }
        long id;
        try {
            id = jdbc.sql("""
                            INSERT INTO goods_ai_run (provider, status, min_confidence, created_by, shadow)
                            VALUES (:p, 'RUNNING', :m, :by, :shadow) RETURNING id""")
                    .param("p", backend.name()).param("m", RUN_MIN_CONFIDENCE).param("by", by).param("shadow", shadow)
                    .query(Long.class).single();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new ImportException("Đang có một lần chạy khác, hãy chờ nó xong.");
        }
        activeRun.set(id);
        runner.execute(() -> {
            try {
                runGoods(id, backend, shadow);
            } catch (RuntimeException e) {
                jdbc.sql("UPDATE goods_ai_run SET status = 'FAILED', finished_at = now() WHERE id = :id AND status = 'RUNNING'")
                        .param("id", id).update();
            } finally {
                activeRun.compareAndSet(id, -1);
            }
        });
        return id;
    }

    /** Thân lần chạy (đồng bộ). Tách riêng để test chạy thẳng. */
    void runGoods(long runId, ProductClassifierBackend backend) {
        runGoods(runId, backend, false);
    }

    void runGoods(long runId, ProductClassifierBackend backend, boolean shadow) {
        List<GoodsLine> pending = pendingGoods(RUN_MAX_GOODS);
        jdbc.sql("UPDATE goods_ai_run SET total = :t WHERE id = :id").param("t", pending.size()).param("id", runId).update();
        int processed = 0;
        int applied = 0;
        int skipped = 0;
        for (int from = 0; from < pending.size(); from += ProductAiClassifier.BATCH) {
            List<GoodsLine> chunk = pending.subList(from, Math.min(pending.size(), from + ProductAiClassifier.BATCH));
            List<ProductAiClassifier.Item> items = new ArrayList<>();
            for (int i = 0; i < chunk.size(); i++) {
                // chỉ tên hàng duy nhất đi (đã loại tên chứa thông tin cá nhân), không kèm khách hay vận đơn; che thêm một lớp cho chắc
                items.add(new ProductAiClassifier.Item(i + 1, vn.shop.crm.bot.PiiMasker.mask(chunk.get(i).goods()), null));
            }
            var result = backend.classify(items);
            if (result.isEmpty()) {
                jdbc.sql("""
                                UPDATE goods_ai_run SET status = 'FAILED', finished_at = now(), processed = :p, applied = :a, skipped = :s
                                WHERE id = :id""")
                        .param("p", processed).param("a", applied).param("s", skipped).param("id", runId).update();
                return;
            }
            for (ProductAiClassifier.Suggestion sg : result.get()) {
                String goods = chunk.get((int) sg.id() - 1).goods();
                Set<ProductGroup> keyword = ProductGroup.of(goods);
                boolean keywordExchange = vn.shop.crm.customers.ExchangeRule.isExchange(goods, null, null, null);
                boolean agrees = sg.groups().equals(keyword) && (sg.exchange() == null || sg.exchange() == keywordExchange);
                // AI chỉ được siết: AI thấy đơn đổi mà từ khóa không thì luôn chờ người duyệt (đơn đổi làm khách bị đếm ít lần mua đi)
                boolean apply = !shadow && sg.confidence() >= RUN_MIN_CONFIDENCE && !(Boolean.TRUE.equals(sg.exchange()) && !keywordExchange);
                int n = jdbc.sql("""
                                INSERT INTO goods_ai_rule (goods, groups, confidence, applied, run_id, exchange, keyword_groups, keyword_exchange, agrees)
                                VALUES (:g, CAST(:groups AS text[]), :c, :a, :run, :ex, CAST(:kw AS text[]), :kwex, :agrees)
                                ON CONFLICT (goods) DO NOTHING""")
                        .param("g", goods)
                        .param("groups", sg.groups().stream().map(Enum::name).toArray(String[]::new))
                        .param("c", Math.round(sg.confidence() * 100) / 100.0).param("a", apply).param("run", runId)
                        .param("ex", sg.exchange(), java.sql.Types.BOOLEAN)
                        .param("kw", keyword.stream().map(Enum::name).toArray(String[]::new))
                        .param("kwex", keywordExchange).param("agrees", agrees).update();
                if (n > 0) {
                    if (apply) {
                        applied++;
                    } else {
                        skipped++;
                    }
                }
            }
            processed += chunk.size();
            jdbc.sql("UPDATE goods_ai_run SET processed = :p, applied = :a, skipped = :s WHERE id = :id")
                    .param("p", processed).param("a", applied).param("s", skipped).param("id", runId).update();
        }
        jdbc.sql("UPDATE goods_ai_run SET status = 'DONE', finished_at = now() WHERE id = :id").param("id", runId).update();
        if (applied > 0) {
            events.publishEvent(new GoodsRulesChanged());
        }
    }

    /**
     * Bật dùng thật một lần chạy xem trước: áp dụng các tên mà AI và từ khóa ra cùng kết quả và AI đủ chắc. Tên lệch nhau vẫn chờ duyệt từng tên
     * ({@link #approveGoods}). Trả số tên vừa áp dụng.
     */
    @Transactional
    public int activateGoodsRun(long id) {
        String status = jdbc.sql("SELECT status FROM goods_ai_run WHERE id = :id AND shadow FOR UPDATE").param("id", id)
                .query(String.class).optional().orElseThrow(() -> new ImportException("Không tìm thấy lần chạy xem trước này."));
        if (!"DONE".equals(status)) {
            throw new ImportException("Lần chạy chưa xong, hãy chờ nó xong rồi bật dùng thật.");
        }
        golden.requireGoodEnough(jdbc.sql("SELECT provider FROM goods_ai_run WHERE id = :id").param("id", id).query(String.class).single());
        int n = jdbc.sql("UPDATE goods_ai_rule SET applied = TRUE WHERE run_id = :id AND agrees AND confidence >= :m AND NOT applied")
                .param("id", id).param("m", RUN_MIN_CONFIDENCE).update();
        jdbc.sql("UPDATE goods_ai_run SET shadow = FALSE, applied = applied + :n, skipped = GREATEST(0, skipped - :n) WHERE id = :id")
                .param("n", n).param("id", id).update();
        events.publishEvent(new GoodsRulesChanged());
        return n;
    }

    /** Hoàn tác một lần chạy: xóa mọi kết quả của nó, phân loại quay về TikTok hoặc từ khóa. */
    @Transactional
    public void undoGoodsRun(long id) {
        String status = jdbc.sql("SELECT status FROM goods_ai_run WHERE id = :id FOR UPDATE").param("id", id)
                .query(String.class).optional().orElseThrow(() -> new ImportException("Không tìm thấy lần chạy."));
        if ("RUNNING".equals(status)) {
            throw new ImportException("Lần chạy đang chạy, hãy chờ nó xong rồi hoàn tác.");
        }
        jdbc.sql("DELETE FROM goods_ai_rule WHERE run_id = :id").param("id", id).update();
        jdbc.sql("UPDATE goods_ai_run SET status = 'UNDONE', undone_at = now() WHERE id = :id").param("id", id).update();
        events.publishEvent(new GoodsRulesChanged());
    }

    /** Duyệt tay một kết quả dưới ngưỡng chắc. */
    @Transactional
    public boolean approveGoods(String goods) {
        boolean changed = jdbc.sql("UPDATE goods_ai_rule SET applied = TRUE WHERE goods = :g AND NOT applied").param("g", goods).update() > 0;
        if (changed) {
            events.publishEvent(new GoodsRulesChanged());
        }
        return changed;
    }
}
