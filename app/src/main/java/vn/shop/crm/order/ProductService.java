package vn.shop.crm.order;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import vn.shop.crm.common.ImportException;

import java.util.List;
import java.util.Optional;

/** Danh mục hàng và bảng giá. Giá ở đây là nguồn duy nhất cho đơn bán; không tự giảm giá ngoài bảng này. */
@Service
public class ProductService {

    static final int PRICE_MIN = 1_000;
    static final int PRICE_MAX = 30_000_000;
    static final int WEIGHT_MIN = 10;
    static final int WEIGHT_MAX = 999_000;

    public record Product(long id, String name, String variant, int price, Integer groupPrice, int weightGram,
                          boolean inStock, boolean active) {
        /** Tên đầy đủ để chọn và in: "Áo điều hòa (size L)". */
        public String label() {
            return variant.isBlank() ? name : name + " (" + variant + ")";
        }

        /** Giá bán cho đơn này: khách trong nhóm lấy giá nhóm nếu có. */
        public int priceFor(boolean inGroup) {
            return inGroup && groupPrice != null ? groupPrice : price;
        }

        public String priceText() {
            return Money.format(price);
        }

        public String groupPriceText() {
            return groupPrice == null ? "" : Money.format(groupPrice);
        }
    }

    /** Trạng thái một mặt hàng ghi vào sổ thay đổi. */
    record Snapshot(String name, String variant, int price, Integer groupPrice, int weightGram, boolean inStock, boolean active) {
        static Snapshot of(Product p) {
            return new Snapshot(p.name(), p.variant(), p.price(), p.groupPrice(), p.weightGram(), p.inStock(), p.active());
        }
    }

    /** Một dòng sổ thay đổi để hiện trên trang. {@code undoable}: đây là thay đổi mới nhất của mặt hàng và hàng chưa đổi tiếp. */
    public record Change(long id, long productId, String productLabel, List<String> lines, java.time.OffsetDateTime at, String by,
                         boolean undone, boolean undoable) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String SELECT = "SELECT id, name, variant, price, group_price, weight_gram, in_stock, active FROM product";

    private final JdbcClient jdbc;

    public ProductService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Cả hàng đang bán lẫn đã ngừng, đang bán đứng trước. */
    public List<Product> all() {
        return jdbc.sql(SELECT + " ORDER BY active DESC, lower(name), lower(variant), id").query(this::map).list();
    }

    /** Hàng chọn được khi lập đơn: đang bán và còn hàng. */
    public List<Product> sellable() {
        return jdbc.sql(SELECT + " WHERE active AND in_stock ORDER BY lower(name), lower(variant), id").query(this::map).list();
    }

    public Optional<Product> find(long id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(this::map).optional();
    }

    @Transactional
    public long create(String name, String variant, String price, String groupPrice, Integer weightGram, String user) {
        Input in = validate(name, variant, price, groupPrice, weightGram);
        try {
            long id = jdbc.sql("""
                            INSERT INTO product (name, variant, price, group_price, weight_gram, updated_by)
                            VALUES (:name, :variant, :price, :group, :weight, :by) RETURNING id""")
                    .param("name", in.name).param("variant", in.variant).param("price", in.price).param("group", in.groupPrice)
                    .param("weight", in.weight).param("by", user).query(Long.class).single();
            record(id, null, Snapshot.of(find(id).orElseThrow()), user);
            return id;
        } catch (DuplicateKeyException e) {
            throw new ImportException("Đã có hàng đang bán cùng tên và loại. Hãy sửa dòng đó thay vì thêm mới.");
        }
    }

    @Transactional
    public void update(long id, String name, String variant, String price, String groupPrice, Integer weightGram, String user) {
        Input in = validate(name, variant, price, groupPrice, weightGram);
        Snapshot before = lock(id);
        try {
            jdbc.sql("""
                            UPDATE product SET name = :name, variant = :variant, price = :price, group_price = :group,
                                weight_gram = :weight, updated_at = now(), updated_by = :by WHERE id = :id""")
                    .param("name", in.name).param("variant", in.variant).param("price", in.price).param("group", in.groupPrice)
                    .param("weight", in.weight).param("by", user).param("id", id).update();
            recordIfChanged(id, before, user);
        } catch (DuplicateKeyException e) {
            throw new ImportException("Đã có hàng đang bán cùng tên và loại.");
        }
    }

    @Transactional
    public void setInStock(long id, boolean inStock, String user) {
        Snapshot before = lock(id);
        jdbc.sql("UPDATE product SET in_stock = :v, updated_at = now(), updated_by = :by WHERE id = :id")
                .param("v", inStock).param("by", user).param("id", id).update();
        recordIfChanged(id, before, user);
    }

    @Transactional
    public void setActive(long id, boolean active, String user) {
        Snapshot before = lock(id);
        try {
            jdbc.sql("UPDATE product SET active = :v, updated_at = now(), updated_by = :by WHERE id = :id")
                    .param("v", active).param("by", user).param("id", id).update();
        } catch (DuplicateKeyException e) {
            throw new ImportException("Không bán lại được: đã có hàng khác cùng tên và loại đang bán.");
        }
        recordIfChanged(id, before, user);
    }

    /** Hoàn tác một thay đổi: chỉ khi đó là thay đổi mới nhất của mặt hàng và hàng vẫn đúng như sau thay đổi đó. */
    @Transactional
    public void undo(long changeId, String user) {
        record Row(long productId, String before, String after, boolean undone) {
        }
        Row row = jdbc.sql("SELECT product_id, before, after, undone_at IS NOT NULL AS undone FROM product_change WHERE id = :id")
                .param("id", changeId)
                .query((rs, i) -> new Row(rs.getLong("product_id"), rs.getString("before"), rs.getString("after"), rs.getBoolean("undone")))
                .optional().orElseThrow(() -> new ImportException("Không tìm thấy thay đổi."));
        if (row.undone() || row.before() == null) {
            throw new ImportException("Thay đổi này không hoàn tác được.");
        }
        Snapshot current = lock(row.productId());
        Long latest = jdbc.sql("SELECT max(id) FROM product_change WHERE product_id = :p AND undone_at IS NULL")
                .param("p", row.productId()).query(Long.class).single();
        if (latest == null || latest != changeId || !current.equals(parse(row.after()))) {
            throw new ImportException("Mặt hàng đã đổi tiếp sau thay đổi này. Hãy hoàn tác thay đổi mới nhất trước, hoặc sửa tay.");
        }
        Snapshot b = parse(row.before());
        try {
            jdbc.sql("""
                            UPDATE product SET name = :name, variant = :variant, price = :price, group_price = :group, weight_gram = :weight,
                                in_stock = :stock, active = :active, updated_at = now(), updated_by = :by WHERE id = :id""")
                    .param("name", b.name()).param("variant", b.variant()).param("price", b.price()).param("group", b.groupPrice())
                    .param("weight", b.weightGram()).param("stock", b.inStock()).param("active", b.active()).param("by", user)
                    .param("id", row.productId()).update();
        } catch (DuplicateKeyException e) {
            throw new ImportException("Không hoàn tác được: đã có hàng khác cùng tên và loại đang bán.");
        }
        jdbc.sql("UPDATE product_change SET undone_at = now(), undone_by = :by WHERE id = :id")
                .param("by", user).param("id", changeId).update();
    }

    /** Những thay đổi gần nhất, mới trước. */
    public List<Change> recentChanges(int limit) {
        return jdbc.sql("""
                        SELECT c.id, c.product_id, c.before, c.after, c.created_at, c.created_by, c.undone_at IS NOT NULL AS undone,
                               c.undone_at IS NULL AND c.before IS NOT NULL AND c.id = (SELECT max(x.id) FROM product_change x
                                   WHERE x.product_id = c.product_id AND x.undone_at IS NULL) AS undoable
                        FROM product_change c ORDER BY c.id DESC LIMIT :n""")
                .param("n", limit)
                .query((rs, i) -> {
                    Snapshot after = parse(rs.getString("after"));
                    Snapshot before = rs.getString("before") == null ? null : parse(rs.getString("before"));
                    String label = after.variant().isBlank() ? after.name() : after.name() + " (" + after.variant() + ")";
                    return new Change(rs.getLong("id"), rs.getLong("product_id"), label, describe(before, after),
                            rs.getObject("created_at", java.time.OffsetDateTime.class), rs.getString("created_by"),
                            rs.getBoolean("undone"), rs.getBoolean("undoable"));
                })
                .list();
    }

    static List<String> describe(Snapshot b, Snapshot a) {
        if (b == null) {
            return List.of("Thêm mới, giá " + Money.format(a.price()) + " đ");
        }
        List<String> lines = new java.util.ArrayList<>();
        if (!b.name().equals(a.name()) || !b.variant().equals(a.variant())) {
            lines.add("Đổi tên hoặc loại");
        }
        if (b.price() != a.price()) {
            lines.add("Giá bán " + Money.format(b.price()) + " → " + Money.format(a.price()) + " đ");
        }
        if (!java.util.Objects.equals(b.groupPrice(), a.groupPrice())) {
            lines.add("Giá nhóm " + money(b.groupPrice()) + " → " + money(a.groupPrice()));
        }
        if (b.weightGram() != a.weightGram()) {
            lines.add("Cân nặng " + b.weightGram() + " → " + a.weightGram() + " g");
        }
        if (b.inStock() != a.inStock()) {
            lines.add(a.inStock() ? "Ghi còn hàng" : "Ghi hết hàng");
        }
        if (b.active() != a.active()) {
            lines.add(a.active() ? "Bán lại" : "Ngừng bán");
        }
        return lines;
    }

    private static String money(Integer v) {
        return v == null ? "không có" : Money.format(v) + " đ";
    }

    /** Khóa dòng hàng trong giao dịch để trạng thái "trước" trong sổ đúng với thay đổi. */
    private Snapshot lock(long id) {
        return jdbc.sql(SELECT + " WHERE id = :id FOR UPDATE").param("id", id).query(this::map).optional()
                .map(Snapshot::of).orElseThrow(() -> new ImportException("Không tìm thấy mặt hàng."));
    }

    private void recordIfChanged(long id, Snapshot before, String user) {
        Snapshot after = Snapshot.of(find(id).orElseThrow());
        if (!after.equals(before)) {
            record(id, before, after, user);
        }
    }

    private void record(long productId, Snapshot before, Snapshot after, String user) {
        jdbc.sql("INSERT INTO product_change (product_id, before, after, created_by) VALUES (:p, CAST(:b AS jsonb), CAST(:a AS jsonb), :by)")
                .param("p", productId).param("b", before == null ? null : JSON.writeValueAsString(before))
                .param("a", JSON.writeValueAsString(after)).param("by", user).update();
    }

    private static Snapshot parse(String json) {
        return JSON.readValue(json, Snapshot.class);
    }

    private record Input(String name, String variant, int price, Integer groupPrice, int weight) {
    }

    private static Input validate(String name, String variant, String price, String groupPrice, Integer weightGram) {
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        String v = variant == null ? "" : variant.strip().replaceAll("\\s+", " ");
        if (n.isEmpty() || n.length() > 120) {
            throw new ImportException("Tên hàng cần từ 1 đến 120 chữ.");
        }
        if (v.length() > 60) {
            throw new ImportException("Loại hoặc cỡ tối đa 60 chữ.");
        }
        Integer p = Money.parse(price, "Giá bán", PRICE_MIN, PRICE_MAX);
        if (p == null) {
            throw new ImportException("Chưa nhập giá bán.");
        }
        Integer g = Money.parse(groupPrice, "Giá trong nhóm", PRICE_MIN, PRICE_MAX);
        if (g != null && g > p) {
            throw new ImportException("Giá trong nhóm không được cao hơn giá bán.");
        }
        if (weightGram == null || weightGram < WEIGHT_MIN || weightGram > WEIGHT_MAX) {
            throw new ImportException("Cân nặng (gam) phải từ " + WEIGHT_MIN + " đến " + Money.format(WEIGHT_MAX) + ".");
        }
        return new Input(n, v, p, g, weightGram);
    }

    private Product map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Product(rs.getLong("id"), rs.getString("name"), rs.getString("variant"), rs.getInt("price"),
                rs.getObject("group_price", Integer.class), rs.getInt("weight_gram"), rs.getBoolean("in_stock"), rs.getBoolean("active"));
    }
}
