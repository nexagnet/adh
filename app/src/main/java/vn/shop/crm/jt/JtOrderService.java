package vn.shop.crm.jt;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.common.PhoneNormalizer;
import vn.shop.crm.geo.AdminUnits;
import vn.shop.crm.order.Order;
import vn.shop.crm.order.OrderService;
import vn.shop.crm.order.OrderStatus;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Đưa đơn bán lên J&T. Luật chính:
 * <ul>
 *   <li>Đổi sang {@code DANG_TAO} và lưu TRƯỚC khi gọi J&T; sập giữa chừng thì đơn thành {@code CHUA_RO}.</li>
 *   <li>Không rõ J&T đã nhận chưa thì KHÔNG tự gọi lại. Người phải bấm "Kiểm lại"; J&T trả lời chưa có đơn thì mới được "Thử lại" (giữ nguyên mã đơn,
 *       J&T chặn trùng mã).</li>
 *   <li>Đơn của môi trường thử không đem sang môi trường thật và ngược lại.</li>
 * </ul>
 */
@Service
public class JtOrderService {

    /** Mã lỗi J&T "Data not found". */
    private static final String NOT_FOUND_CODE = "999002000";
    public static final String CHECKED_NOT_FOUND = "Đã hỏi J&T: chưa có đơn này. Được bấm Thử lại, giữ nguyên mã đơn.";
    private static final int STALE_MINUTES = 5;

    public record Quote(String price, String codFee, String insuranceFee) {
    }

    public record Scan(String time, String status, String place) {
    }

    private final JdbcClient jdbc;
    private final OrderService orders;
    private final JtGateway gateway;
    private final JtProperties props;
    private final AutoOrderPolicy auto;
    private final TransactionTemplate tx;

    public JtOrderService(JdbcClient jdbc, OrderService orders, JtGateway gateway, JtProperties props, AutoOrderPolicy auto,
                          PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.gateway = gateway;
        this.props = props;
        this.auto = auto;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Đơn kẹt ở "Đang tạo" quá lâu (hệ thống dừng giữa chừng) thành "Chưa rõ". */
    public void sweepStale() {
        jdbc.sql("""
                        UPDATE sales_order SET status = 'CHUA_RO', jt_error = 'Hệ thống dừng giữa chừng khi đang gọi J&T', updated_at = now()
                        WHERE status = 'DANG_TAO' AND updated_at < now() - make_interval(mins => :m)""")
                .param("m", STALE_MINUTES).update();
    }

    /** Người bấm "Tạo đơn trên J&T" (hoặc "Thử lại"). */
    public OrderStatus create(long id, String user) {
        requireEnabled();
        sweepStale();
        Order claimed = tx.execute(s -> {
            Order o = lock(id);
            boolean retry = o.status() == OrderStatus.CHUA_RO && CHECKED_NOT_FOUND.equals(o.reviewReason());
            if (!o.status().editable() && !retry) {
                throw new ImportException(o.status() == OrderStatus.CHUA_RO
                        ? "Chưa rõ J&T đã nhận đơn chưa: bấm Kiểm lại trước."
                        : "Đơn ở trạng thái \"" + o.status().label() + "\" nên không tạo được.");
            }
            if (retry) {
                // gửi lại ĐÚNG nội dung đã gửi lần đầu: không kiểm giá hay tồn kho lại (đơn "Chưa rõ" không sửa được)
                requireSameEnv(o);
            } else {
                List<String> problems = orders.problems(o);
                if (!problems.isEmpty()) {
                    throw new ImportException(String.join(" ", problems));
                }
            }
            claim(id, user, false);
            return o;
        });
        return send(claimed);
    }

    /** Tự tạo (không người bấm). Không đạt điều kiện thì ghi lý do vào đơn, trả {@code false}. */
    public boolean autoCreate(long id) {
        if (!gateway.enabled()) {
            return false;
        }
        sweepStale();
        Order claimed = tx.execute(s -> {
            // hai đơn không cùng lọt qua trần: các lượt tự tạo xếp hàng ở đây
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('order.auto'))").query((rs, i) -> 0).single();
            Order o = lock(id);
            List<String> blockers = new ArrayList<>(auto.blockers(o));
            if (o.status() != OrderStatus.NHAP) {
                blockers.add("Đơn không còn là đơn nháp.");
            }
            if (!blockers.isEmpty()) {
                jdbc.sql("UPDATE sales_order SET review_reason = :r, updated_at = now() WHERE id = :id AND status IN ('NHAP', 'LOI')")
                        .param("r", clip(String.join(" ", blockers))).param("id", id).update();
                return null;
            }
            claim(id, "tro-ly-ai", true);
            return o;
        });
        if (claimed == null) {
            return false;
        }
        boolean ok = send(claimed) == OrderStatus.DA_TAO;
        auto.recordResult(ok);
        return ok;
    }

    /** Hỏi J&T xem đơn "Chưa rõ" đã tồn tại chưa. Không tạo gì. */
    public String check(long id) {
        requireEnabled();
        sweepStale();
        Order o = find(id);
        if (o.status() != OrderStatus.CHUA_RO) {
            throw new ImportException("Chỉ kiểm lại đơn đang \"Chưa rõ\".");
        }
        requireSameEnv(o);
        JtResult r = gateway.printOrder(o.jtRef());
        if (r instanceof JtResult.Ok(JsonNode data) && !text(data, "billCode").isEmpty()) {
            jdbc.sql("""
                            UPDATE sales_order SET status = 'DA_TAO', bill_code = :bill, jt_error = NULL, review_reason = NULL, updated_at = now()
                            WHERE id = :id AND status = 'CHUA_RO'""")
                    .param("bill", text(data, "billCode")).param("id", id).update();
            return "J&T đã có đơn này, mã vận đơn " + text(data, "billCode") + ".";
        }
        if (r instanceof JtResult.Rejected rejected && NOT_FOUND_CODE.equals(rejected.code())) {
            jdbc.sql("UPDATE sales_order SET review_reason = :r, updated_at = now() WHERE id = :id AND status = 'CHUA_RO'")
                    .param("r", CHECKED_NOT_FOUND).param("id", id).update();
            return CHECKED_NOT_FOUND;
        }
        return "Chưa kiểm được (" + describe(r) + "). Xem trên trang J&T, tìm theo mã đơn " + o.jtRef() + ".";
    }

    public void cancel(long id, String reason) {
        requireEnabled();
        Order o = find(id);
        if (o.status() != OrderStatus.DA_TAO) {
            throw new ImportException("Chỉ hủy được đơn đã tạo trên J&T.");
        }
        requireSameEnv(o);
        if (reason == null || reason.isBlank()) {
            throw new ImportException("Ghi lý do hủy.");
        }
        JtResult r = gateway.cancelOrder(o.jtRef(), reason);
        if (r instanceof JtResult.Ok) {
            jdbc.sql("""
                            UPDATE sales_order SET status = 'HUY', jt_error = NULL, review_reason = NULL, updated_at = now()
                            WHERE id = :id AND status = 'DA_TAO'""")
                    .param("id", id).update();
            return;
        }
        if (r instanceof JtResult.Rejected rejected) {
            throw new ImportException("J&T không cho hủy: " + rejected.message());
        }
        jdbc.sql("UPDATE sales_order SET review_reason = :r, updated_at = now() WHERE id = :id AND status = 'DA_TAO'")
                .param("r", "Chưa rõ J&T đã hủy chưa: kiểm trên trang J&T.").param("id", id).update();
        throw new ImportException("Chưa rõ J&T đã hủy chưa. Kiểm trên trang J&T trước khi bấm hủy lần nữa.");
    }

    /** Hủy trên J&T rồi chép sang một đơn nháp mới để sửa và tạo lại. Trả mã đơn nháp mới. */
    public long cancelAndRecreate(long id, String reason, String user) {
        cancel(id, reason);
        return orders.copyToDraft(id, user);
    }

    public byte[] label(long id) {
        requireEnabled();
        Order o = find(id);
        if (o.status() != OrderStatus.DA_TAO) {
            throw new ImportException("Chỉ in phiếu cho đơn đã tạo trên J&T.");
        }
        requireSameEnv(o);
        JtResult r = gateway.printOrder(o.jtRef());
        if (r instanceof JtResult.Ok(JsonNode data)) {
            String pdf = text(data, "base64EncodeContent");
            if (!pdf.isEmpty()) {
                try {
                    return Base64.getMimeDecoder().decode(pdf);
                } catch (IllegalArgumentException e) {
                    throw new ImportException("Phiếu J&T trả về không đọc được.");
                }
            }
        }
        throw new ImportException("Chưa lấy được phiếu (" + describe(r) + ").");
    }

    public Quote quote(long id) {
        requireEnabled();
        Order o = find(id);
        if (o.provinceCode() == null || o.wardCode() == null || o.lines().isEmpty()) {
            throw new ImportException("Cần chọn xã phường và món hàng trước khi xem cước.");
        }
        JtResult r = gateway.quote(parcel(o));
        if (r instanceof JtResult.Ok(JsonNode data) && !text(data, "price").isEmpty()) {
            return new Quote(text(data, "price"), text(data, "codfee"), text(data, "insurancefee"));
        }
        throw new ImportException("J&T chưa trả cước (" + describe(r) + ").");
    }

    /** Hành trình gần nhất, mới trước. Không lấy tên và số của nhân viên giao. */
    public List<Scan> track(long id) {
        requireEnabled();
        Order o = find(id);
        if (o.billCode() == null) {
            throw new ImportException("Đơn chưa có mã vận đơn.");
        }
        requireSameEnv(o);
        JtResult r = gateway.trace(o.billCode());
        if (!(r instanceof JtResult.Ok(JsonNode data)) || data == null) {
            throw new ImportException("Chưa tra được hành trình (" + describe(r) + ").");
        }
        List<Scan> scans = new ArrayList<>();
        for (JsonNode bill : data) {
            JsonNode details = bill.get("details");
            if (details == null) {
                continue;
            }
            for (JsonNode d : details) {
                scans.add(new Scan(text(d, "scanTime"), text(d, "scanTypeName"), text(d, "scanNetworkProvince")));
            }
        }
        scans.sort((a, b) -> b.time().compareTo(a.time()));
        return scans.size() > 10 ? scans.subList(0, 10) : scans;
    }

    /** Người đánh dấu một đơn tự tạo là sai. */
    public void markWrong(long id, String user) {
        int n = jdbc.sql("UPDATE sales_order SET wrong_at = now(), updated_at = now() WHERE id = :id AND auto_created AND wrong_at IS NULL")
                .param("id", id).update();
        if (n == 0) {
            throw new ImportException("Chỉ đánh dấu được đơn tự tạo, mỗi đơn một lần.");
        }
        auto.afterWrongMark(user);
    }

    // ---------- nội bộ ----------

    private void claim(long id, String user, boolean automatic) {
        jdbc.sql("""
                        UPDATE sales_order SET status = 'DANG_TAO', auto_created = :auto, jt_env = :env, jt_error = NULL, review_reason = NULL,
                            confirmed_at = now(), confirmed_by = :by, updated_at = now() WHERE id = :id""")
                .param("auto", automatic).param("env", gateway.env()).param("by", user).param("id", id).update();
    }

    private OrderStatus send(Order o) {
        JtResult r;
        try {
            r = gateway.createOrder(parcel(o));
        } catch (RuntimeException e) {
            r = new JtResult.Unknown("Lỗi khi gọi J&T: " + e.getClass().getSimpleName());
        }
        if (r instanceof JtResult.Ok(JsonNode data) && !text(data, "billCode").isEmpty()) {
            return finish(o.id(), OrderStatus.DA_TAO, text(data, "billCode"), fee(data), null);
        }
        if (r instanceof JtResult.Rejected rejected) {
            if (JtGateway.DUPLICATE_CODE.equals(rejected.code())) {
                finish(o.id(), OrderStatus.CHUA_RO, null, null, "J&T báo mã đơn đã tồn tại");
                check(o.id());
                return find(o.id()).status();
            }
            return finish(o.id(), OrderStatus.LOI, null, null, rejected.code() + " " + rejected.message());
        }
        return finish(o.id(), OrderStatus.CHUA_RO, null, null, r instanceof JtResult.Unknown u ? u.reason() : "J&T không trả mã vận đơn");
    }

    private OrderStatus finish(long id, OrderStatus status, String billCode, Integer fee, String error) {
        jdbc.sql("""
                        UPDATE sales_order SET status = :status, bill_code = :bill, jt_fee = :fee, jt_error = :error, updated_at = now()
                        WHERE id = :id AND status IN ('DANG_TAO', 'CHUA_RO')""")
                .param("status", status.name()).param("bill", billCode).param("fee", fee).param("error", error == null ? null : clip(error))
                .param("id", id).update();
        return status;
    }

    private JtParcel parcel(Order o) {
        AdminUnits units = AdminUnits.standard();
        JtParcel.Party sender = new JtParcel.Party(props.senderName(), national(props.senderPhone()),
                units.province(props.senderProvinceCode()).orElseThrow().name(),
                units.ward(props.senderWardCode()).orElseThrow().fullName(), props.senderAddress());
        JtParcel.Party receiver = new JtParcel.Party(o.receiverName(), national(o.receiverPhone()),
                units.province(o.provinceCode()).orElseThrow().name(), units.ward(o.wardCode()).orElseThrow().fullName(), o.addressLine());
        return new JtParcel(o.jtRef(), sender, receiver, o.goodsValue(), o.codAmount(), o.weightGram(), o.note(),
                o.lines().stream().map(l -> new JtParcel.Item(l.name(), l.quantity(), l.unitPrice())).toList());
    }

    /** Dạng trong nước không dấu cách: "0912345678". */
    private static String national(String phone) {
        return PhoneNormalizer.toE164(phone).map(p -> "0" + p.substring(3)).orElse(phone);
    }

    private Order find(long id) {
        return orders.find(id).orElseThrow(() -> new ImportException("Không tìm thấy đơn."));
    }

    private Order lock(long id) {
        jdbc.sql("SELECT id FROM sales_order WHERE id = :id FOR UPDATE").param("id", id).query(Long.class).optional()
                .orElseThrow(() -> new ImportException("Không tìm thấy đơn."));
        return find(id);
    }

    private void requireEnabled() {
        if (!gateway.enabled()) {
            throw new ImportException("API J&T đang tắt. Bật bằng cấu hình trên máy chủ (APP_JT_ENABLED).");
        }
    }

    private void requireSameEnv(Order o) {
        if (o.jtEnv() != null && !o.jtEnv().equals(gateway.env())) {
            throw new ImportException("Đơn này tạo ở môi trường " + ("THAT".equals(o.jtEnv()) ? "chính thức" : "thử")
                    + " của J&T, hệ thống đang ở môi trường khác.");
        }
    }

    private static Integer fee(JsonNode data) {
        JsonNode f = data.get("inquiryFee");
        return f == null || !f.isNumber() ? null : (int) Math.round(f.asDouble());
    }

    private static String text(JsonNode data, String field) {
        JsonNode v = data == null ? null : data.get(field);
        return v == null || v.isNull() ? "" : v.asString();
    }

    private static String describe(JtResult r) {
        return switch (r) {
            case JtResult.Rejected rejected -> "J&T: " + rejected.message();
            case JtResult.Unknown unknown -> unknown.reason();
            case JtResult.Ok ok -> "J&T trả thiếu dữ liệu";
        };
    }

    private static String clip(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300);
    }

}
