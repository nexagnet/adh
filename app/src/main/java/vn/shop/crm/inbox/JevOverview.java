package vn.shop.crm.inbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.JevProperties;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Màn "Jev" ở trang Trợ lý AI: Jev có đang chạy không, đã đọc những tin nào cạnh nhãn DeepSeek, và nút thử một câu.
 * CHỈ ĐỌC (và một lượt gọi Jev khi người bấm Thử): không đổi chế độ (chế độ chỉ đặt ở máy chủ, cố ý), không gửi gì cho khách, không lưu chữ.
 * Chữ người gõ vào ô thử luôn đi qua {@link RefusalClassifier#prepare} (che số điện thoại và tên) như tin khách thật.
 */
@Service
public class JevOverview {

    /** Nhãn tiếng Việt cho ý định Jev trả về. */
    public static final Map<String, String> INTENT_LABELS = Map.of(
            "TU_CHOI", "Từ chối", "KHIEU_NAI", "Phàn nàn, báo lỗi", "MUON_MUA", "Muốn mua", "CAU_HOI", "Hỏi chung về nhóm, ưu đãi",
            "DONG_Y", "Đồng ý", "KHAC", "Chào, cảm ơn", "KHONG_RO", "Không rõ");

    public static String intentLabel(String code) {
        if (code == null) {
            return "(không có)";
        }
        return INTENT_LABELS.getOrDefault(code, code);
    }

    public record State(boolean enabled, boolean hasKey, String model, String mode, String modeHint, boolean paused, int callsToday,
                        int dailyLimit, int failuresToday, double stopThreshold, double safetyThreshold) {
    }

    /** Một dòng đọc gần đây. Chỉ số và nhãn, không có chữ khách. */
    public record Row(OffsetDateTime at, String route, String deepseek, String jev, double jevConfidence, double stop, double safety, double urgency, String acted) {
    }

    public record Totals(int total, int agree, int jevStopOnly, int deepseekStopOnly, int safety) {
    }

    /** Kết quả thử một câu: {@code reading} rỗng nghĩa là Jev tắt, hết lượt, đang nghỉ hoặc gọi lỗi. */
    public record Trial(String masked, Optional<InboundSecondReader.Reading> reading) {
    }

    private final DecisionGate gate;
    private final JevProperties props;
    private final InboundSecondReader reader;
    private final JdbcClient jdbc;

    public JevOverview(DecisionGate gate, JevProperties props, InboundSecondReader reader, JdbcClient jdbc) {
        this.gate = gate;
        this.props = props;
        this.reader = reader;
        this.jdbc = jdbc;
    }

    public State state() {
        DecisionGate.Status s = gate.status();
        JevProperties.InboxMode mode = reader.mode();
        String hint = switch (mode) {
            case OFF -> "Jev chưa đọc tin khách. Muốn chạy so sánh thì nhờ người quản máy chủ đặt chế độ \"Chạy bóng\" (SHADOW).";
            case SHADOW -> "Chạy bóng: Jev đọc song song với AI chính và chỉ ghi lại để so sánh. Không đổi cách gửi tin, không dừng khách nào.";
            case TIGHTEN -> "Làm chặt hơn: Jev được tạm dừng khách và báo người thật khi nghe ra khách muốn ngừng hoặc có nguy cơ an toàn. Không bao giờ nới việc gì.";
        };
        String modeLabel = switch (mode) {
            case OFF -> "Tắt";
            case SHADOW -> "Chạy bóng (chỉ ghi để so sánh)";
            case TIGHTEN -> "Làm chặt hơn";
        };
        return new State(props.enabled(), props.apiKey() != null && !props.apiKey().isBlank(), gate.model(), modeLabel, hint,
                s.paused(), s.callsToday(), s.dailyLimit(), s.failuresToday(), reader.stopThreshold(), reader.safetyThreshold());
    }

    public List<Row> recent(int limit) {
        return jdbc.sql("""
                        SELECT created_at, route, deepseek_label, deepseek_outcome, jev_intent, jev_intent_conf, p_stop, p_safety, urgency, acted
                        FROM inbox_second_reading ORDER BY id DESC LIMIT :n""")
                .param("n", limit)
                .query((rs, n) -> new Row(rs.getObject("created_at", OffsetDateTime.class), rs.getString("route"),
                        rs.getString("deepseek_label") != null ? rs.getString("deepseek_label") : ("OK".equals(rs.getString("deepseek_outcome")) ? null : "(AI chính không đọc được)"),
                        rs.getString("jev_intent"), rs.getDouble("jev_intent_conf"), rs.getDouble("p_stop"), rs.getDouble("p_safety"), rs.getDouble("urgency"), rs.getString("acted")))
                .list();
    }

    /** Số liệu 30 ngày: hai bên đồng ý, Jev nghe ra "muốn ngừng" mà AI chính không gắn từ chối (và ngược lại), tin nhắc nguy cơ an toàn. */
    public Totals totals() {
        double stop = props.stopThreshold();
        double safety = props.safetyThreshold();
        return jdbc.sql("""
                        SELECT count(*) AS total,
                               count(*) FILTER (WHERE jev_intent = deepseek_label) AS agree,
                               count(*) FILTER (WHERE p_stop >= :stop AND coalesce(deepseek_label, '') <> 'TU_CHOI') AS jev_stop_only,
                               count(*) FILTER (WHERE p_stop < 0.5 AND deepseek_label = 'TU_CHOI') AS deepseek_stop_only,
                               count(*) FILTER (WHERE p_safety >= :safety) AS safety
                        FROM inbox_second_reading WHERE created_at > now() - interval '30 days'""")
                .param("stop", stop).param("safety", safety)
                .query((rs, n) -> new Totals(rs.getInt("total"), rs.getInt("agree"), rs.getInt("jev_stop_only"), rs.getInt("deepseek_stop_only"), rs.getInt("safety")))
                .single();
    }

    /** Thử một câu: che chữ, hỏi Jev đúng năm câu như khi đọc tin thật, không lưu gì. */
    public Trial tryText(String raw) {
        String masked = RefusalClassifier.prepare(raw == null ? "" : raw);
        if (masked.isBlank()) {
            return new Trial(masked, Optional.empty());
        }
        return new Trial(masked, reader.read(masked));
    }

    /** Xác suất theo từng ý định, sắp giảm dần, để hiện cho người đọc. */
    public static Map<String, Double> sorted(Map<String, Double> p) {
        Map<String, Double> out = new LinkedHashMap<>();
        p.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }
}
