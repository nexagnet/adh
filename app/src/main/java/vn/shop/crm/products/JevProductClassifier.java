package vn.shop.crm.products;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.contact.ProductGroup;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Đề xuất nhóm hàng bằng Jev của TypeSafe AI qua lớp dùng chung {@link DecisionGate} (công tắc {@code APP_JEV_ENABLED}, khóa {@code APP_JEV_API_KEY}
 * hay {@code JEV_API_KEY}, phiên bản mô hình ghim, trần lượt mỗi ngày và cầu dao: tất cả cấu hình ở {@code vn.shop.crm.ai.decision}). Mỗi sản phẩm một lượt gọi
 * với các câu có/không: một câu cho mỗi nhóm, và từ 16/12/2026 (rà soát, việc 8) thêm một câu "đơn đổi, gửi bù hay trả hàng"; nhóm nào có xác suất
 * từ 0,5 thì được đề xuất, độ chắc là mức chắc thấp nhất trong các câu.
 * Chỉ gửi tên sản phẩm và phân loại hàng của shop, đã cắt ngắn, kèm "Thông tin hàng cho AI" nếu chủ shop đã nạp.
 *
 * <p>Lượt gọi chung trần ngày với người đọc tin đến, nên lần chạy này chừa lại {@link #RESERVE} lượt: sắp chạm mức đó thì dừng
 * (người bấm chạy lại hôm sau, chỉ phần chưa có kết quả được hỏi tiếp). Lỗi hay hết trần ở một sản phẩm thì bỏ cả lô.
 */
public class JevProductClassifier implements ProductClassifierBackend {

    private static final Logger log = LoggerFactory.getLogger(JevProductClassifier.class);

    /** Số lượt Jev trong ngày luôn để dành cho việc đọc tin đến của khách (không bị việc phân nhóm hàng ăn hết). */
    static final int RESERVE = 300;

    static final Map<ProductGroup, String> QUESTIONS = Map.of(
            ProductGroup.AO_DIEU_HOA, "Sản phẩm này có phải là áo điều hòa (áo gắn quạt làm mát), kể cả bộ áo kèm quạt không?",
            ProductGroup.PIN, "Sản phẩm này có phải là pin hoặc bộ pin dùng cho áo điều hòa (hoặc có kèm pin trong bộ) không?",
            ProductGroup.PHU_KIEN_KHAC, "Sản phẩm này có phải là phụ kiện khác của áo điều hòa (quạt rời, củ sạc, dây cáp, túi...) không?",
            ProductGroup.HANG_KHAC, "Sản phẩm này có phải là hàng khác, không liên quan tới áo điều hòa (quần, váy, giày, dép...) không?");

    /** Câu hỏi loại đơn (rà soát 15/12/2026, việc 8): chữ ghi một đơn đổi, gửi bù hay trả hàng chứ không phải mua mới. */
    static final String EXCHANGE = "DON_DOI";
    static final String EXCHANGE_QUESTION = "Dòng chữ này ghi một đơn ĐỔI hàng, GỬI BÙ hàng hoặc TRẢ hàng (không phải khách mua mới) phải không?";

    private final DecisionGate gate;

    private final Supplier<String> catalog;

    public JevProductClassifier(DecisionGate gate) {
        this(gate, () -> "");
    }

    /** {@code catalog}: "Thông tin hàng cho AI" của shop ({@link ProductCatalog}), đọc lại ở mỗi lượt hỏi; rỗng thì không gửi kèm. */
    public JevProductClassifier(DecisionGate gate, Supplier<String> catalog) {
        this.gate = gate;
        this.catalog = catalog;
    }

    @Override
    public String name() {
        return "jev";
    }

    @Override
    public boolean enabled() {
        return gate.enabled();
    }

    @Override
    public String version() {
        return "jev " + gate.model();
    }

    @Override
    public Optional<List<ProductAiClassifier.Suggestion>> classify(List<ProductAiClassifier.Item> items) {
        if (!enabled()) {
            return Optional.empty();
        }
        DecisionGate.Status st = gate.status();
        if (st.paused() || st.dailyLimit() - st.callsToday() - items.size() < RESERVE) {
            log.info("Jev gần hết trần lượt hôm nay: dừng phân loại nhóm hàng để chừa lượt cho tin đến");
            return Optional.empty();
        }
        List<ProductAiClassifier.Suggestion> out = new ArrayList<>();
        for (ProductAiClassifier.Item it : items) {
            Optional<Map<String, Double>> p = ask(it);
            if (p.isEmpty()) {
                return Optional.empty();
            }
            Map<ProductGroup, Double> groups = new LinkedHashMap<>();
            QUESTIONS.keySet().forEach(g -> groups.put(g, p.get().get(g.name())));
            decide(it.id(), groups, p.get().get(EXCHANGE)).ifPresent(out::add);
        }
        return Optional.of(out);
    }

    /** Từ ba xác suất ra đề xuất: nhóm nào từ 0,5 thì chọn; không nhóm nào thì không đề xuất. */
    static Optional<ProductAiClassifier.Suggestion> decide(long id, Map<ProductGroup, Double> probs) {
        return decide(id, probs, null);
    }

    /** Như trên, kèm xác suất "đơn đổi" ({@code null} nếu không hỏi); câu đó cũng góp vào độ chắc. */
    static Optional<ProductAiClassifier.Suggestion> decide(long id, Map<ProductGroup, Double> probs, Double exchangeP) {
        EnumSet<ProductGroup> groups = EnumSet.noneOf(ProductGroup.class);
        double confidence = 1;
        for (ProductGroup g : QUESTIONS.keySet()) {
            Double p = probs.get(g);
            if (p == null) {
                return Optional.empty();
            }
            if (p >= 0.5) {
                groups.add(g);
            }
            confidence = Math.min(confidence, Math.max(p, 1 - p));
        }
        Boolean exchange = null;
        if (exchangeP != null) {
            exchange = exchangeP >= 0.5;
            confidence = Math.min(confidence, Math.max(exchangeP, 1 - exchangeP));
        }
        return groups.isEmpty() ? Optional.empty() : Optional.of(new ProductAiClassifier.Suggestion(id, groups, confidence, exchange));
    }

    private Optional<Map<String, Double>> ask(ProductAiClassifier.Item it) {
        Map<String, DecisionClient.Question> questions = new LinkedHashMap<>();
        QUESTIONS.forEach((g, text) -> questions.put(g.name(), new DecisionClient.Noul(text, null, null)));
        questions.put(EXCHANGE, new DecisionClient.Noul(EXCHANGE_QUESTION, null, null));
        String info = catalog.get();
        String state = (info.isBlank() ? ""
                : "Danh mục hàng của cửa hàng (chỉ để hiểu chữ viết tắt, KHÔNG phải sản phẩm đang hỏi):\n" + info + "\n\nSản phẩm đang hỏi:\n")
                + "Tên sản phẩm: " + ProductAiClassifier.prepare(it.name())
                + (it.variation() == null || it.variation().isBlank() ? "" : "\nPhân loại hàng: " + ProductAiClassifier.prepare(it.variation()));
        Optional<DecisionClient.Answers> answers = gate.ask(state, questions);
        if (answers.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (String key : questions.keySet()) {
            DecisionClient.NoulAnswer a = answers.get().noul(key);
            if (a == null) {
                return Optional.empty();
            }
            out.put(key, a.probability());
        }
        return Optional.of(out);
    }
}
