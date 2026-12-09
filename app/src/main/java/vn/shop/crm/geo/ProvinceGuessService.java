package vn.shop.crm.geo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.Decisions;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Jev đoán tỉnh cho khách mà quy tắc {@link VnGeo} bó tay (chủ dự án duyệt 09/12/2026: gửi PHẦN ĐUÔI địa chỉ đã bỏ số nhà/đường/chữ số
 * sang Jev, xem {@link ProvinceTail}). CHỈ GỢI Ý: kết quả nằm ở trạng thái PENDING cho tới khi người bấm xác nhận; chỉ khi đó tỉnh
 * mới ghi vào khách. Chỉ nhận phương án đủ chắc và không phải "không rõ"; không bao giờ đè lên tỉnh đã đoán được bằng quy tắc.
 */
@Service
public class ProvinceGuessService {

    static final double MIN = 0.9;
    /** Số khách hỏi tối đa mỗi lần bấm. */
    public static final int MAX_PER_RUN = 100;
    private static final int SCAN = 1000;

    public record Pending(long customerId, String tail, String provinceCode, String provinceName, double probability) {
    }

    public record RunResult(int asked, int guessed) {
    }

    private final JdbcClient jdbc;
    private final DecisionGate gate;
    private final Map<String, String> keyToCode = new LinkedHashMap<>();
    private final Map<String, String> options = new LinkedHashMap<>();

    public ProvinceGuessService(JdbcClient jdbc, DecisionGate gate) {
        this.jdbc = jdbc;
        this.gate = gate;
        for (Province p : VnGeo.all()) {
            String key = p.code().replace('-', '_');
            keyToCode.put(key, p.code());
            options.put(key, "Tỉnh/thành phố " + p.name() + ".");
        }
        options.put(Decisions.UNSURE, "Không đủ thông tin để biết chắc, hoặc không phải địa chỉ ở Việt Nam, hoặc có thể thuộc nhiều tỉnh.");
    }

    public boolean available() {
        return gate.enabled();
    }

    /** Số khách chưa rõ tỉnh (chỉ số tổng hợp). */
    public long unknownCount() {
        return jdbc.sql("SELECT count(*) FROM customer WHERE province IS NULL").query(Long.class).single();
    }

    public long pendingCount() {
        return jdbc.sql("SELECT count(*) FROM province_guess WHERE state = 'PENDING'").query(Long.class).single();
    }

    /** Các gợi ý đang chờ người xem (đuôi địa chỉ hiện lại từ địa chỉ khách để người kiểm tra; không lưu chữ). */
    public List<Pending> pending() {
        record Row(long id, String address, String province, double probability, String hash) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT c.id, c.address, g.province, g.probability, g.tail_hash
                        FROM province_guess g JOIN customer c ON c.id = g.customer_id
                        WHERE g.state = 'PENDING' AND c.province IS NULL
                        ORDER BY g.probability DESC, c.id""")
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getString("address"), rs.getString("province"),
                        rs.getDouble("probability"), rs.getString("tail_hash"))).list();
        List<Pending> out = new ArrayList<>();
        for (Row r : rows) {
            if (!ProvinceTail.hash(r.address()).equals(r.hash())) {
                continue; // địa chỉ đã đổi từ lúc đoán: gợi ý cũ không còn hợp
            }
            VnGeo.byCode(r.province()).ifPresent(p -> out.add(new Pending(r.id(), ProvinceTail.of(r.address()), p.code(), p.name(), r.probability())));
        }
        return out;
    }

    /** Hỏi Jev cho các khách chưa rõ tỉnh và chưa có gợi ý cho đúng địa chỉ hiện tại. */
    public RunResult run() {
        record Cand(long id, String address, String hash) {
        }
        if (!gate.enabled()) {
            return new RunResult(0, 0);
        }
        List<Cand> todo = new ArrayList<>();
        var rows = jdbc.sql("""
                        SELECT c.id, c.address, g.tail_hash AS old_hash
                        FROM customer c LEFT JOIN province_guess g ON g.customer_id = c.id
                        WHERE c.province IS NULL AND c.address IS NOT NULL AND c.address <> ''
                        ORDER BY c.id LIMIT :n""")
                .param("n", SCAN)
                .query((rs, i) -> new Object[]{rs.getLong("id"), rs.getString("address"), rs.getString("old_hash")}).list();
        for (Object[] r : rows) {
            if (todo.size() >= MAX_PER_RUN) {
                break;
            }
            String hash = ProvinceTail.hash((String) r[1]);
            if (hash.isEmpty() || hash.equals(r[2])) {
                continue; // không đủ chữ để đoán, hoặc đã hỏi/đã quyết cho đúng địa chỉ này
            }
            todo.add(new Cand((Long) r[0], (String) r[1], hash));
        }
        if (todo.isEmpty()) {
            return new RunResult(0, 0);
        }
        int guessed = 0;
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, todo.size()));
        try {
            List<Future<Optional<Guess>>> futures = new ArrayList<>();
            for (Cand c : todo) {
                futures.add(pool.submit(() -> one(ProvinceTail.of(c.address()))));
            }
            for (int i = 0; i < todo.size(); i++) {
                Optional<Guess> g;
                try {
                    g = futures.get(i).get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (java.util.concurrent.ExecutionException e) {
                    continue;
                }
                if (g.isPresent()) {
                    save(todo.get(i).id(), g.get(), todo.get(i).hash());
                    guessed++;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return new RunResult(todo.size(), guessed);
    }

    record Guess(String code, double probability) {
    }

    Optional<Guess> one(String tail) {
        if (tail.isEmpty()) {
            return Optional.empty();
        }
        String state = "Phần cuối của một địa chỉ nhận hàng ở Việt Nam (đã bỏ số nhà, tên đường và chữ số): «" + tail + "»";
        DecisionClient.Question q = Decisions.choice(
                "Địa chỉ này thuộc tỉnh hoặc thành phố trực thuộc trung ương nào? Dùng danh sách 63 tỉnh, thành theo cách chia trước năm 2025.", options);
        return gate.ask(state, Map.of("tinh", q)).map(a -> a.choice("tinh")).flatMap(this::accept);
    }

    Optional<Guess> accept(DecisionClient.ChoiceAnswer c) {
        return Decisions.confident(c, MIN).map(keyToCode::get).map(code -> new Guess(code, Decisions.probabilityOfChoice(c)));
    }

    private void save(long customerId, Guess g, String hash) {
        jdbc.sql("""
                        INSERT INTO province_guess (customer_id, province, probability, tail_hash, state)
                        VALUES (:id, :p, :prob, :hash, 'PENDING')
                        ON CONFLICT (customer_id) DO UPDATE SET province = EXCLUDED.province, probability = EXCLUDED.probability,
                            tail_hash = EXCLUDED.tail_hash, state = 'PENDING', created_at = now(), decided_at = NULL, decided_by = NULL""")
                .param("id", customerId).param("p", g.code()).param("prob", g.probability()).param("hash", hash).update();
    }

    /** Người xác nhận các gợi ý: ghi tỉnh vào khách (chỉ khi khách vẫn chưa rõ tỉnh và địa chỉ chưa đổi). @return số khách đã ghi */
    @Transactional
    public int accept(List<Long> customerIds, String by) {
        int n = 0;
        for (long id : customerIds) {
            var row = jdbc.sql("""
                            SELECT g.province, g.tail_hash, c.address, c.province AS current
                            FROM province_guess g JOIN customer c ON c.id = g.customer_id
                            WHERE g.customer_id = :id AND g.state = 'PENDING'""")
                    .param("id", id)
                    .query((rs, i) -> new String[]{rs.getString("province"), rs.getString("tail_hash"), rs.getString("address"), rs.getString("current")})
                    .optional();
            if (row.isEmpty()) {
                continue;
            }
            String[] r = row.get();
            if (r[3] != null || VnGeo.byCode(r[0]).isEmpty() || !ProvinceTail.hash(r[2]).equals(r[1])) {
                continue;
            }
            jdbc.sql("UPDATE province_guess SET state = 'ACCEPTED', decided_at = now(), decided_by = :by WHERE customer_id = :id")
                    .param("by", by).param("id", id).update();
            n += jdbc.sql("UPDATE customer SET province = :p WHERE id = :id AND province IS NULL").param("p", r[0]).param("id", id).update();
        }
        return n;
    }

    /** Người bỏ gợi ý: không hỏi lại cho đúng địa chỉ này. */
    @Transactional
    public int reject(List<Long> customerIds, String by) {
        int n = 0;
        for (long id : customerIds) {
            n += jdbc.sql("UPDATE province_guess SET state = 'REJECTED', decided_at = now(), decided_by = :by WHERE customer_id = :id AND state = 'PENDING'")
                    .param("by", by).param("id", id).update();
        }
        return n;
    }
}
