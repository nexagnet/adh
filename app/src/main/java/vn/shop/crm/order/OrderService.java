package vn.shop.crm.order;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.common.PhoneNormalizer;
import vn.shop.crm.geo.AddressMatch;
import vn.shop.crm.geo.AddressMatcher;
import vn.shop.crm.geo.AdminProvince;
import vn.shop.crm.geo.AdminUnits;
import vn.shop.crm.geo.AdminWard;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Lập và sửa đơn bán. Giá, tổng tiền, cân nặng do mã tính từ bảng giá, không nhận từ người gọi hay AI. Không gọi J&T ở đây (xem gói {@code jt}).
 *
 * <p>Địa chỉ: chỉ tự điền xã phường khi {@link AddressMatcher} khớp duy nhất; còn lại người chọn.
 */
@Service
public class OrderService {

    public static final int MAX_LINES = 20;
    public static final int MAX_GOODS_VALUE = 30_000_000;
    static final int NAME_MAX = 40;
    static final int ADDRESS_MAX = 250;

    /** Một dòng muốn mua. */
    public record Item(long productId, int quantity) {
    }

    /** Dữ liệu để lập đơn mới. {@code addressText} là địa chỉ khách viết; {@code evidence} là câu khách đã nói (đơn từ tin nhắn). */
    public record NewOrder(String source, String phone, String name, String addressText, List<Item> items, String note,
                           Long accountId, String evidence, String createdBy) {
    }

    private record Known(long id, String name, String address, boolean inGroup) {
    }

    private final JdbcClient jdbc;
    private final ProductService products;

    public OrderService(JdbcClient jdbc, ProductService products) {
        this.jdbc = jdbc;
        this.products = products;
    }

    @Transactional
    public long create(NewOrder in) {
        String phone = requirePhone(in.phone());
        Optional<Known> known = jdbc.sql("""
                        SELECT c.id, c.name, c.address,
                               EXISTS (SELECT 1 FROM invitation i WHERE i.customer_id = c.id AND i.joined_at IS NOT NULL) AS in_group
                        FROM customer c WHERE c.phone = :phone""")
                .param("phone", phone)
                .query((rs, i) -> new Known(rs.getLong("id"), rs.getString("name"), rs.getString("address"), rs.getBoolean("in_group")))
                .optional();
        boolean inGroup = known.map(Known::inGroup).orElse(false);
        String name = clip(firstNonBlank(in.name(), known.map(Known::name).orElse(null)), NAME_MAX);
        String address = clip(firstNonBlank(in.addressText(), known.map(Known::address).orElse(null)), ADDRESS_MAX);
        AddressMatch match = AddressMatcher.standard().match(address);
        List<Order.Line> lines = linesFor(in.items(), inGroup);
        long id = jdbc.sql("""
                        INSERT INTO sales_order (source, customer_id, account_id, receiver_name, receiver_phone, province_code, ward_code,
                            address_line, in_group, note, evidence, created_by)
                        VALUES (:source, :customer, :account, :name, :phone, :province, :ward, :address, :inGroup, :note, :evidence, :by)
                        RETURNING id""")
                .param("source", in.source()).param("customer", known.map(Known::id).orElse(null)).param("account", in.accountId())
                .param("name", name).param("phone", phone)
                .param("province", match.province() == null ? null : match.province().code())
                .param("ward", match.ward() == null ? null : match.ward().code())
                .param("address", address).param("inGroup", inGroup).param("note", clip(nz(in.note()), 200))
                .param("evidence", in.evidence() == null ? null : clip(in.evidence(), 2000)).param("by", in.createdBy())
                .query(Long.class).single();
        // mã gửi J&T: id cộng thời điểm lập, để khôi phục cơ sở dữ liệu từ bản sao cũ không cấp lại mã đã gửi đi
        jdbc.sql("UPDATE sales_order SET jt_ref = :ref WHERE id = :id")
                .param("ref", "ADH" + id + "T" + Instant.now().getEpochSecond()).param("id", id).update();
        writeLines(id, lines);
        return id;
    }

    @Transactional
    public void updateReceiver(long id, String name, String phone, String addressLine, String provinceCode, String wardCode, String note) {
        requireEditable(lock(id));
        String e164 = requirePhone(phone);
        AdminUnits units = AdminUnits.standard();
        String province = blankToNull(provinceCode);
        if (province != null && units.province(province).isEmpty()) {
            throw new ImportException("Tỉnh không hợp lệ.");
        }
        String ward = blankToNull(wardCode);
        // đổi tỉnh thì xã cũ không còn đúng: bỏ, người chọn lại trong tỉnh mới
        if (ward != null && (province == null || !units.ward(ward).map(w -> w.provinceCode().equals(province)).orElse(false))) {
            ward = null;
        }
        jdbc.sql("""
                        UPDATE sales_order SET receiver_name = :name, receiver_phone = :phone, address_line = :address,
                            province_code = :province, ward_code = :ward, note = :note, review_reason = NULL, updated_at = now()
                        WHERE id = :id""")
                .param("name", clip(nz(name), NAME_MAX)).param("phone", e164).param("address", clip(nz(addressLine), ADDRESS_MAX))
                .param("province", province).param("ward", ward).param("note", clip(nz(note), 200)).param("id", id).update();
    }

    @Transactional
    public void replaceItems(long id, List<Item> items) {
        Order order = requireEditable(lock(id));
        writeLines(id, linesFor(items, order.inGroup()));
    }

    @Transactional
    public void cancelDraft(long id) {
        Order o = lock(id);
        if (!o.status().editable()) {
            throw new ImportException("Đơn đã gửi J&T: hãy dùng nút hủy trên J&T.");
        }
        jdbc.sql("UPDATE sales_order SET status = 'HUY', updated_at = now() WHERE id = :id").param("id", id).update();
    }

    /** Chép một đơn sang đơn nháp mới với giá hiện tại (dùng khi "Hủy và tạo lại"). Món hết hàng bị bỏ và ghi lại để người xem. */
    @Transactional
    public long copyToDraft(long id, String user) {
        Order o = find(id).orElseThrow(() -> new ImportException("Không tìm thấy đơn."));
        List<Item> keep = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (Order.Line l : o.lines()) {
            if (l.productId() != null && products.find(l.productId()).filter(p -> p.active() && p.inStock()).isPresent()) {
                keep.add(new Item(l.productId(), l.quantity()));
            } else {
                dropped.add(l.name());
            }
        }
        long copy = create(new NewOrder(o.source(), o.receiverPhone(), o.receiverName(), o.addressLine(), keep, o.note(),
                o.accountId(), o.evidence(), user));
        updateReceiver(copy, o.receiverName(), o.receiverPhone(), o.addressLine(), o.provinceCode(), o.wardCode(), o.note());
        if (!dropped.isEmpty()) {
            jdbc.sql("UPDATE sales_order SET review_reason = :r WHERE id = :id")
                    .param("r", clip("Đã bỏ món hết hàng: " + String.join(", ", dropped), 300)).param("id", copy).update();
        }
        return copy;
    }

    /** Những thứ còn thiếu hoặc sai để gửi được J&T. Rỗng nghĩa là gửi được. */
    public List<String> problems(Order o) {
        List<String> out = new ArrayList<>();
        if (o.receiverName().isBlank()) {
            out.add("Chưa có tên người nhận.");
        }
        if (PhoneNormalizer.toE164(o.receiverPhone()).isEmpty()) {
            out.add("Số điện thoại người nhận chưa hợp lệ.");
        }
        if (o.provinceCode() == null) {
            out.add("Chưa chọn tỉnh, thành.");
        } else if (o.wardCode() == null) {
            out.add("Chưa chọn xã, phường.");
        }
        if (o.addressLine().isBlank()) {
            out.add("Chưa có số nhà, đường hoặc thôn.");
        }
        if (o.lines().isEmpty()) {
            out.add("Chưa có món hàng nào.");
        }
        for (Order.Line l : o.lines()) {
            ProductService.Product p = l.productId() == null ? null : products.find(l.productId()).orElse(null);
            if (p == null || !p.active() || !p.inStock()) {
                out.add("\"" + l.name() + "\" đã hết hàng hoặc ngừng bán.");
            } else if (p.priceFor(o.inGroup()) != l.unitPrice()) {
                out.add("Giá \"" + l.name() + "\" đã đổi: bấm lưu lại món hàng để lấy giá mới.");
            }
        }
        return out;
    }

    public Optional<Order> find(long id) {
        return query("WHERE o.id = :id", Map.of("id", id), 1).stream().findFirst();
    }

    /** Đơn mới nhất trước; {@code status} rỗng là tất cả. */
    public List<Order> list(OrderStatus status, int limit) {
        return status == null ? query("", Map.of(), limit) : query("WHERE o.status = :status", Map.of("status", status.name()), limit);
    }

    public long count(OrderStatus status) {
        return jdbc.sql("SELECT count(*) FROM sales_order WHERE status = :s").param("s", status.name()).query(Long.class).single();
    }

    // ---------- nội bộ ----------

    private Order lock(long id) {
        jdbc.sql("SELECT id FROM sales_order WHERE id = :id FOR UPDATE").param("id", id).query(Long.class).optional()
                .orElseThrow(() -> new ImportException("Không tìm thấy đơn."));
        return find(id).orElseThrow();
    }

    private static Order requireEditable(Order o) {
        if (!o.status().editable()) {
            throw new ImportException("Đơn ở trạng thái \"" + o.status().label() + "\" nên không sửa được.");
        }
        return o;
    }

    private static String requirePhone(String phone) {
        return PhoneNormalizer.toE164(phone).orElseThrow(() -> new ImportException("Số điện thoại người nhận không hợp lệ."));
    }

    private List<Order.Line> linesFor(List<Item> items, boolean inGroup) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        if (items.size() > MAX_LINES) {
            throw new ImportException("Một đơn tối đa " + MAX_LINES + " dòng hàng.");
        }
        List<Order.Line> lines = new ArrayList<>();
        long goods = 0;
        for (Item item : items) {
            if (item.quantity() < 1 || item.quantity() > 99) {
                throw new ImportException("Số lượng mỗi món từ 1 đến 99.");
            }
            ProductService.Product p = products.find(item.productId()).filter(ProductService.Product::active)
                    .orElseThrow(() -> new ImportException("Món hàng không còn trong bảng giá."));
            if (!p.inStock()) {
                throw new ImportException("\"" + p.label() + "\" đang hết hàng.");
            }
            lines.add(new Order.Line(p.id(), p.label(), item.quantity(), p.priceFor(inGroup), p.weightGram()));
            goods += (long) item.quantity() * p.priceFor(inGroup);
        }
        if (goods > MAX_GOODS_VALUE) {
            throw new ImportException("Giá trị hàng vượt " + Money.format(MAX_GOODS_VALUE) + " đ J&T cho phép.");
        }
        return lines;
    }

    private void writeLines(long orderId, List<Order.Line> lines) {
        jdbc.sql("DELETE FROM sales_order_line WHERE order_id = :id").param("id", orderId).update();
        long goods = 0;
        long weight = 0;
        for (Order.Line l : lines) {
            jdbc.sql("""
                            INSERT INTO sales_order_line (order_id, product_id, name, quantity, unit_price, weight_gram)
                            VALUES (:o, :p, :name, :q, :price, :weight)""")
                    .param("o", orderId).param("p", l.productId()).param("name", l.name()).param("q", l.quantity())
                    .param("price", l.unitPrice()).param("weight", l.weightGram()).update();
            goods += (long) l.quantity() * l.unitPrice();
            weight += (long) l.quantity() * l.weightGram();
        }
        // chỉ thu hộ COD; "miễn ship" nghĩa là shop trả cước, khách chỉ trả tiền hàng
        jdbc.sql("UPDATE sales_order SET goods_value = :g, cod_amount = :g, weight_gram = :w, updated_at = now() WHERE id = :id")
                .param("g", goods).param("w", weight).param("id", orderId).update();
    }

    private List<Order> query(String where, Map<String, Object> params, int limit) {
        var spec = jdbc.sql("SELECT o.* FROM sales_order o " + where + " ORDER BY o.id DESC LIMIT :limit").param("limit", limit);
        for (var e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        AdminUnits units = AdminUnits.standard();
        return spec.query((rs, i) -> {
            long id = rs.getLong("id");
            String province = rs.getString("province_code");
            String ward = rs.getString("ward_code");
            return new Order(id, rs.getString("jt_ref"), rs.getString("source"), OrderStatus.valueOf(rs.getString("status")),
                    rs.getBoolean("auto_created"), rs.getObject("customer_id", Long.class), rs.getObject("account_id", Long.class),
                    rs.getString("receiver_name"), rs.getString("receiver_phone"),
                    province, units.province(province).map(AdminProvince::fullName).orElse(null),
                    ward, units.ward(ward).map(AdminWard::fullName).orElse(null),
                    rs.getString("address_line"), rs.getBoolean("in_group"), rs.getInt("goods_value"), rs.getInt("cod_amount"),
                    rs.getInt("weight_gram"), rs.getString("note"), rs.getString("evidence"), rs.getString("review_reason"),
                    rs.getString("bill_code"), rs.getObject("jt_fee", Integer.class), rs.getString("jt_env"), rs.getString("jt_error"),
                    rs.getObject("wrong_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class),
                    rs.getString("created_by"), linesOf(id));
        }).list();
    }

    private List<Order.Line> linesOf(long orderId) {
        return jdbc.sql("SELECT product_id, name, quantity, unit_price, weight_gram FROM sales_order_line WHERE order_id = :id ORDER BY id")
                .param("id", orderId)
                .query((rs, i) -> new Order.Line(rs.getObject("product_id", Long.class), rs.getString("name"), rs.getInt("quantity"),
                        rs.getInt("unit_price"), rs.getInt("weight_gram")))
                .list();
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : nz(b);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String clip(String s, int max) {
        String t = s.strip().replaceAll("\\s+", " ");
        return t.length() <= max ? t : t.substring(0, max);
    }
}
