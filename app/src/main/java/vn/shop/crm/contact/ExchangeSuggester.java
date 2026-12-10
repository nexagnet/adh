package vn.shop.crm.contact;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gợi ý "dấu hiệu đơn đổi" bằng Jev để chủ shop khỏi tự nghĩ từ khóa cho {@link ExchangeMarkers}. CHỈ GỢI Ý: kết quả hiện ở trang xem trước
 * kèm nhãn "AI đoán" và số đơn/khách khớp; người tick rồi bấm lưu mới có hiệu lực, và bộ lọc vẫn chạy bằng đúng các từ khóa đã lưu.
 *
 * <p>Chỉ gửi TỪNG TỪ đơn lẻ (chữ cái, 2 đến 30 ký tự) lấy từ mã đơn của shop, tên hàng và trạng thái gốc của hãng, không bao giờ gửi cả câu,
 * số điện thoại, tên hay địa chỉ khách. Chặt hơn Jev: cần xác suất từ {@link #MIN}, bỏ từ khớp quá nhiều đơn (là từ chung chung, không phải dấu hiệu).
 */
@Service
public class ExchangeSuggester {

    public enum Source {
        ORDER_REF("Mã đơn của shop", "order_ref", "mã đơn hàng do shop tự đặt"),
        GOODS("Tên hàng", "goods", "tên hàng hóa trong đơn"),
        STATUS("Trạng thái của hãng", "raw_status", "trạng thái gốc hãng vận chuyển ghi cho đơn");

        private final String label;
        private final String column;
        private final String describe;

        Source(String label, String column, String describe) {
            this.label = label;
            this.column = column;
            this.describe = describe;
        }

        public String label() {
            return label;
        }
    }

    /** Một từ khóa AI đoán, kèm số đơn và số khách khớp (để người xem trước khi lưu). */
    public record Candidate(Source source, String word, double probability, long shipments, long customers) {
    }

    static final double MIN = 0.9;
    /** Từ nằm trong quá nhiều đơn thì không phải dấu hiệu riêng của đơn đổi. */
    static final double MAX_SHARE = 0.3;
    static final int MIN_SHIPMENTS_TOTAL = 10;
    static final int PER_SOURCE = 100;
    static final int BATCH = 20;
    private static final Pattern WORD = Pattern.compile("\\p{L}{2,30}");

    private final JdbcClient jdbc;
    private final DecisionGate gate;

    public ExchangeSuggester(JdbcClient jdbc, DecisionGate gate) {
        this.jdbc = jdbc;
        this.gate = gate;
    }

    public boolean available() {
        return gate.enabled();
    }

    /** Từ khóa ứng viên theo từng nguồn: từ nào xuất hiện ở ít nhất một đơn, bỏ từ quá chung, nhiều đơn trước. Khóa: từ (đã viết thường) -> số đơn. */
    Map<Source, Map<String, Integer>> candidates() {
        record Row(String orderRef, String goods, String status) {
        }
        List<Row> rows = jdbc.sql("SELECT order_ref, goods, raw_status FROM shipment LIMIT 50000")
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3))).list();
        Map<Source, Map<String, Integer>> out = new LinkedHashMap<>();
        for (Source s : Source.values()) {
            Map<String, Integer> count = new LinkedHashMap<>();
            for (Row r : rows) {
                String text = switch (s) {
                    case ORDER_REF -> r.orderRef();
                    case GOODS -> r.goods();
                    case STATUS -> r.status();
                };
                words(text).forEach(w -> count.merge(w, 1, Integer::sum));
            }
            int limit = (int) Math.floor(rows.size() * MAX_SHARE);
            Map<String, Integer> top = new LinkedHashMap<>();
            if (rows.size() >= MIN_SHIPMENTS_TOTAL) {
                count.entrySet().stream().filter(e -> e.getValue() <= limit)
                        .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                        .limit(PER_SOURCE).forEach(e -> top.put(e.getKey(), e.getValue()));
            }
            out.put(s, top);
        }
        return out;
    }

    /** Các từ khác nhau (chữ thường, mỗi từ một lần) trong một đoạn chữ. */
    static java.util.Set<String> words(String text) {
        java.util.Set<String> set = new java.util.LinkedHashSet<>();
        if (text == null) {
            return set;
        }
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            set.add(m.group());
        }
        return set;
    }

    /** Hỏi Jev và trả các từ đủ chắc, kèm số khớp. Rỗng nếu Jev tắt, hết lượt hoặc không chắc từ nào. */
    public List<Candidate> suggest() {
        if (!gate.enabled()) {
            return List.of();
        }
        List<Candidate> out = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            record Job(Source source, Map<String, DecisionClient.Question> questions, Map<String, String> keyToWord, Future<Optional<DecisionClient.Answers>> result) {
            }
            List<Job> jobs = new ArrayList<>();
            for (var e : candidates().entrySet()) {
                List<String> words = new ArrayList<>(e.getValue().keySet());
                for (int from = 0; from < words.size(); from += BATCH) {
                    List<String> part = words.subList(from, Math.min(words.size(), from + BATCH));
                    Map<String, DecisionClient.Question> qs = new LinkedHashMap<>();
                    Map<String, String> keyToWord = new LinkedHashMap<>();
                    for (int i = 0; i < part.size(); i++) {
                        String key = "t" + i;
                        qs.put(key, new DecisionClient.Noul("Từ khóa «" + part.get(i) + "» có trong " + e.getKey().describe
                                + " của một đơn. Đơn chứa từ khóa này có phải là đơn ĐỔI hoặc GỬI LẠI hàng (không phải khách mua mới) không?", null, null));
                        keyToWord.put(key, part.get(i));
                    }
                    String state = "Cửa hàng bán áo điều hòa và phụ kiện. Dữ liệu là " + e.getKey().describe + ". Đơn đổi hoặc gửi lại hàng là đơn "
                            + "gửi bù, đổi size, đổi hàng lỗi, bảo hành. Đơn mua mới là đơn khách đặt mua lần đầu hoặc mua thêm.";
                    jobs.add(new Job(e.getKey(), qs, keyToWord, pool.submit(() -> gate.ask(state, qs))));
                }
            }
            for (Job j : jobs) {
                Optional<DecisionClient.Answers> answers;
                try {
                    answers = j.result().get();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (java.util.concurrent.ExecutionException ex) {
                    continue;
                }
                answers.ifPresent(a -> j.keyToWord().forEach((key, word) -> {
                    if (a.byName().get(key) instanceof DecisionClient.NoulAnswer n && n.probability() >= MIN) {
                        long[] c = matches(j.source(), word);
                        if (c[0] > 0) {
                            out.add(new Candidate(j.source(), word, n.probability(), c[0], c[1]));
                        }
                    }
                }));
            }
        } finally {
            pool.shutdownNow();
        }
        out.sort(java.util.Comparator.comparingDouble(Candidate::probability).reversed().thenComparing(Candidate::word));
        return out;
    }

    /** Số đơn và số khách khớp một từ khóa (cùng cách so khớp với bộ lọc: chứa chữ, không phân biệt hoa thường). */
    long[] matches(Source s, String word) {
        return jdbc.sql("SELECT count(*), count(DISTINCT receiver_phone) FROM shipment WHERE strpos(lower(coalesce(" + s.column + ", '')), :w) > 0")
                .param("w", word.toLowerCase(Locale.ROOT)).query((rs, i) -> new long[]{rs.getLong(1), rs.getLong(2)}).single();
    }

    /** Gộp từ khóa người đã tick vào cách nhận biết hiện có (không bớt từ nào đang có). Mỗi ô tối đa 10 từ như trước. */
    public void apply(Map<Source, List<String>> picked, ExchangeMarkers markers, String by) {
        ExchangeMarkers.Markers cur = markers.get();
        markers.save(join(cur.orderRef(), picked.get(Source.ORDER_REF)), join(cur.goods(), picked.get(Source.GOODS)),
                join(cur.status(), picked.get(Source.STATUS)), by);
    }

    private static String join(List<String> existing, List<String> add) {
        List<String> all = new ArrayList<>(existing);
        if (add != null) {
            all.addAll(add);
        }
        return String.join(",", all);
    }
}
