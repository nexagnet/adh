package vn.shop.crm.imports;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.shipping.StatusKey;
import vn.shop.crm.tiktok.TikTokBuyerService;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Nhập file đơn hàng xuất từ TikTok Seller Center (Đơn hàng, Xuất) để có DANH MỤC SẢN PHẨM của shop (chủ dự án chốt 09/12/2026, phương án B):
 * tên sản phẩm, SKU, phân loại hàng, để gán nhóm hàng ở trang "Nhóm hàng" và làm mẫu chuẩn khi đọc tên hàng mẹ gõ ở đơn J&amp;T.
 *
 * <p>16/12/2026 (rà soát 15/12, việc 10, chủ dự án duyệt): đơn TikTok là bán TRÊN SÀN, TikTok tự gửi hàng và che số điện thoại; khách được mời
 * chỉ đến từ đơn J&amp;T/Viettel Post ngoài sàn. Vì vậy file này KHÔNG còn tạo hay ghép khách (từ 11/12 đến 16/12 có tạo khách theo ID TikTok).
 * Các cột người mua trong file bị bỏ qua. Sau khi xác nhận nhập thì xóa nội dung file gốc.
 *
 * <p>18/12/2026 (chủ dự án yêu cầu): TÙY CHỌN (người dùng phải tự tick) lưu thêm danh sách khách mua trên TikTok vào bảng RIÊNG
 * ({@link TikTokBuyerService}), khóa là số điện thoại nếu đầy đủ, không thì ID TikTok; tách hẳn khách J&amp;T, không dùng để mời Zalo. Không tick thì
 * các cột người mua vẫn không được đọc như trước. File này không tạo đơn và không đổi trạng thái đơn.
 */
@Service
public class TikTokImportService {

    /**
     * Các cột cần lấy từ file TikTok, kèm từ khóa để đoán cột (chỉ gợi ý, người dùng luôn xác nhận được). Cột sản phẩm luôn đọc. Cột người mua
     * ({@link #buyer()}) CHỈ đọc khi người dùng tick lưu khách TikTok (18/12/2026); không bao giờ đọc tên hay địa chỉ người mua.
     */
    public enum Field {
        TRACKING_NO("Mã vận đơn (trùng với mã vận đơn J&T/Viettel Post)", true, false,
                List.of("tracking id", "tracking number", "tracking no", "ma van don", "tracking", "van don")),
        PRODUCT_NAME("Tên sản phẩm", true, false,
                List.of("product name", "ten san pham", "san pham", "item name")),
        SKU("SKU của sản phẩm (nên chọn SKU người bán)", false, false,
                List.of("seller sku", "sku nguoi ban", "ma sku nguoi ban", "sku id", "ma sku", "sku")),
        VARIATION("Phân loại hàng (màu, cỡ...)", false, false,
                List.of("variation", "phan loai hang", "phan loai")),
        // Các cột dưới đây chỉ được đọc khi người dùng tick "lưu khách TikTok" (xem Mapping.saveBuyers); không có tên, địa chỉ người mua.
        BUYER_ID("ID tài khoản TikTok của người mua (Buyer Username)", false, true,
                List.of("buyer username", "buyer user name", "buyer id", "ten dang nhap nguoi mua", "ten nguoi dung nguoi mua")),
        PHONE("Số điện thoại người mua (chỉ lưu khi file có số đầy đủ, số bị che bằng * sẽ bỏ qua)", false, true,
                List.of("phone #", "phone", "so dien thoai", "sdt")),
        ORDER_NO("Mã đơn hàng TikTok (Order ID)", false, true,
                List.of("order id", "ma don hang", "order no", "order number")),
        ORDER_TIME("Thời gian đặt đơn", false, true,
                List.of("created time", "order created time", "order time", "thoi gian tao", "thoi gian dat hang", "ngay tao don")),
        ORDER_STATUS("Trạng thái đơn (đơn đã hủy không tính là khách mua)", false, true,
                List.of("order status", "trang thai don hang", "trang thai don"));

        private final String label;
        private final boolean required;
        private final boolean buyer;
        private final List<String> synonyms;

        Field(String label, boolean required, boolean buyer, List<String> synonyms) {
            this.label = label;
            this.required = required;
            this.buyer = buyer;
            this.synonyms = synonyms;
        }

        public String label() {
            return label;
        }

        public boolean required() {
            return required;
        }

        /** Cột thuộc phần khách TikTok (tùy chọn, chỉ đọc khi người dùng tick lưu khách). */
        public boolean buyer() {
            return buyer;
        }
    }
    /** {@code saveBuyers}: người dùng tick lưu danh sách khách TikTok (mặc định không); không tick thì cột người mua không được đọc. */
    public record Mapping(int headerRow, Map<Field, String> columns, boolean saveBuyers) {
        public Mapping(int headerRow, Map<Field, String> columns) {
            this(headerRow, columns, false);
        }
    }

    public record FileView(long id, String filename, String status, int headerRow, List<String> headers,
                           List<List<String>> sampleRows, Map<Field, String> suggested) {
        public boolean committed() {
            return "COMMITTED".equals(status);
        }
    }

    public record RowError(int rowNumber, String message) implements java.io.Serializable {
    }

    /** Phần khách TikTok của lần nhập (chỉ có khi tick lưu khách). */
    public record BuyerReport(TikTokBuyerService.Result result, int skippedRows, int cancelledRows, int maskedPhoneRows)
            implements java.io.Serializable {
    }

    public record Report(int totalRows, int validRows, int errorRows, int withoutTracking, int duplicatesInFile,
                         int orders, int linkedOrders, int products, int newProducts,
                         List<RowError> sampleErrors, BuyerReport buyers) implements java.io.Serializable {
        public int unlinkedOrders() {
            return orders - linkedOrders;
        }
    }

    public record Past(long id, String filename, java.time.OffsetDateTime committedAt, int validRows) {
    }

    /** Một dòng hàng đã đọc: chỉ mã vận đơn và thông tin sản phẩm. */
    private record Item(int rowNumber, String trackingNo, String productKey, String sku, String name, String variation) {
    }

    private record Parsed(List<Item> items, List<RowError> errors, int errorCount, int totalRows, int withoutTracking,
                          int duplicates, List<TikTokBuyerService.Row> buyerRows, int buyerSkipped, int buyerCancelled,
                          int buyerMasked) {
    }

    private record Staged(long id, String filename, String status, byte[] content) {
    }

    public static final String CARRIER_TAG = "TIKTOK";
    static final int MAX_NAME = 300;
    static final int MAX_SKU = 100;
    static final int MAX_VARIATION = 200;
    private static final int SAMPLE_ROWS = 3;
    private static final int SAMPLE_ERRORS = 30;
    private static final int CHUNK = 1000;

    private final JdbcClient jdbc;
    private final TikTokBuyerService buyers;
    private final int maxRows;
    private final long maxUncompressedBytes;

    public TikTokImportService(JdbcClient jdbc, TikTokBuyerService buyers, @Value("${app.imports.max-rows:50000}") int maxRows,
                               @Value("${app.imports.max-uncompressed-bytes:104857600}") long maxUncompressedBytes) {
        this.jdbc = jdbc;
        this.buyers = buyers;
        this.maxRows = maxRows;
        this.maxUncompressedBytes = maxUncompressedBytes;
    }

    // ================= tải lên & chọn cột =================

    @Transactional
    public long createBatch(String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw new ImportException("Chưa chọn file hoặc file rỗng.");
        }
        List<List<String>> rows = TabularReader.read(content, maxUncompressedBytes); // báo lỗi sớm nếu không đọc được
        if (rows.size() > maxRows + 25L) {
            throw new ImportException("File có quá nhiều dòng (tối đa " + maxRows + " dòng dữ liệu). Hãy xuất theo từng khoảng ngày.");
        }
        String safe = filename == null || filename.isBlank() ? "file" : filename.strip();
        if (safe.length() > 200) {
            safe = safe.substring(safe.length() - 200);
        }
        return jdbc.sql("""
                        INSERT INTO import_batch (carrier, kind, filename, sha256, file_content)
                        VALUES (:carrier, 'TIKTOK', :filename, :sha, :content) RETURNING id""")
                .param("carrier", CARRIER_TAG).param("filename", safe).param("sha", sha256(content))
                .param("content", content).query(Long.class).single();
    }

    public FileView open(long id, Integer headerRowOverride) {
        Staged s = load(id, false);
        List<List<String>> all = TabularReader.read(s.content(), maxUncompressedBytes);
        int headerRow = headerRowOverride != null ? headerRowOverride : detectHeaderRow(all);
        if (headerRow < 1 || headerRow > all.size()) {
            throw new ImportException("Dòng tiêu đề không hợp lệ (file có " + all.size() + " dòng).");
        }
        List<String> headers = all.get(headerRow - 1).stream().map(h -> h == null ? "" : h.strip())
                .filter(h -> !h.isEmpty()).toList();
        List<List<String>> sample = new ArrayList<>();
        for (int i = headerRow; i < all.size() && sample.size() < SAMPLE_ROWS; i++) {
            if (!ImportService.isBlankRow(all.get(i))) {
                sample.add(all.get(i));
            }
        }
        return new FileView(s.id(), s.filename(), s.status(), headerRow, headers, sample, guess(headers));
    }

    /** Đoán cột theo tiêu đề: ưu tiên khớp chính xác theo thứ tự từ khóa, sau đó mới tới "chứa từ khóa". */
    static Map<Field, String> guess(List<String> headers) {
        Map<Field, String> out = new EnumMap<>(Field.class);
        for (Field f : Field.values()) {
            String found = null;
            for (String syn : f.synonyms) {
                found = headers.stream().filter(h -> StatusKey.of(h).equals(syn)).findFirst().orElse(null);
                if (found != null) {
                    break;
                }
            }
            if (found == null) {
                for (String syn : f.synonyms) {
                    found = headers.stream().filter(h -> StatusKey.of(h).contains(syn) && !rejected(f, StatusKey.of(h)))
                            .findFirst().orElse(null);
                    if (found != null) {
                        break;
                    }
                }
            }
            if (found != null) {
                out.put(f, found);
            }
        }
        return out;
    }

    /** Cột sản phẩm không bao giờ chọn nhầm cột người mua. */
    private static boolean rejected(Field f, String headerKey) {
        return !f.buyer() && isBuyerColumn(headerKey);
    }

    /** Cột của người mua: không bao giờ được gợi ý (tránh chọn nhầm cột có "tên", "địa chỉ" của người mua). */
    private static boolean isBuyerColumn(String key) {
        return key.contains("buyer") || key.contains("nguoi mua") || key.contains("recipient") || key.contains("nguoi nhan")
                || key.contains("phone") || key.contains("dien thoai") || key.contains("address") || key.contains("dia chi");
    }

    // ================= xem trước & xác nhận =================

    public Report preview(long id, Mapping mapping) {
        Staged s = load(id, false);
        requireOpen(s);
        Parsed parsed = parse(s.content(), mapping);
        // 16/12/2026 (rà soát, việc 10): file đơn TikTok là kênh bán khác, không tạo hay ghép khách nữa; chỉ giữ danh mục sản phẩm.
        return report(parsed, linked(parsed.items()), existingProducts(parsed.items()),
                mapping.saveBuyers() ? buyers.preview(parsed.buyerRows()) : null);
    }

    @Transactional
    public Report commit(long id, Mapping mapping) {
        Staged s = load(id, true); // khóa dòng lô: hai lần bấm xác nhận cùng lúc không nhập đôi
        requireOpen(s);
        Parsed parsed = parse(s.content(), mapping);
        if (parsed.items().isEmpty()) {
            throw new ImportException("Không có dòng hợp lệ nào để nhập. Hãy kiểm tra lại các cột đã chọn.");
        }
        Set<String> linked = linked(parsed.items());
        Set<String> existing = existingProducts(parsed.items());
        Map<String, Item> products = new LinkedHashMap<>();
        for (Item it : parsed.items()) {
            products.put(it.productKey(), it); // cùng một sản phẩm xuất hiện nhiều lần: lấy dòng cuối
        }
        for (Item it : products.values()) {
            jdbc.sql("""
                            INSERT INTO tiktok_product (product_key, sku, product_name, variation)
                            VALUES (:key, :sku, :name, :variation)
                            ON CONFLICT (product_key) DO UPDATE SET sku = COALESCE(EXCLUDED.sku, tiktok_product.sku),
                                product_name = EXCLUDED.product_name,
                                variation = COALESCE(EXCLUDED.variation, tiktok_product.variation)""")
                    .param("key", it.productKey()).param("sku", blankToNull(it.sku())).param("name", it.name())
                    .param("variation", blankToNull(it.variation())).update();
        }
        for (Item it : parsed.items()) {
            jdbc.sql("""
                            INSERT INTO tiktok_order_item (tracking_no, product_key, last_batch_id)
                            VALUES (:t, :key, :batch)
                            ON CONFLICT (tracking_no, product_key) DO UPDATE SET last_batch_id = EXCLUDED.last_batch_id,
                                imported_at = now()""")
                    .param("t", it.trackingNo()).param("key", it.productKey()).param("batch", id).update();
        }
        TikTokBuyerService.Result buyerResult = mapping.saveBuyers() ? buyers.record(parsed.buyerRows(), id) : null;
        Report report = report(parsed, linked, existing, buyerResult);
        jdbc.sql("""
                        UPDATE import_batch SET status = 'COMMITTED', committed_at = now(), total_rows = :total,
                            valid_rows = :valid, error_rows = :errors, duplicate_in_file = :dups,
                            file_content = decode('', 'hex')   -- đã nhập xong: không giữ file gốc (chứa tên, SĐT, địa chỉ người mua)
                        WHERE id = :id""")
                .param("total", report.totalRows()).param("valid", report.validRows())
                .param("errors", report.errorRows()).param("dups", report.duplicatesInFile()).param("id", id).update();
        return report;
    }

    /** Các lần nhập TikTok đã xác nhận, mới nhất trước. */
    public List<Past> past() {
        return jdbc.sql("""
                        SELECT id, filename, committed_at, coalesce(valid_rows, 0) AS valid_rows FROM import_batch
                        WHERE kind = 'TIKTOK' AND status = 'COMMITTED' ORDER BY id DESC LIMIT 30""")
                .query((rs, i) -> new Past(rs.getLong("id"), rs.getString("filename"),
                        rs.getObject("committed_at", java.time.OffsetDateTime.class), rs.getInt("valid_rows"))).list();
    }

    // ================= đọc file =================

    private Parsed parse(byte[] content, Mapping mapping) {
        if (mapping == null || mapping.columns().get(Field.TRACKING_NO) == null
                || (mapping.columns().get(Field.PRODUCT_NAME) == null && mapping.columns().get(Field.SKU) == null)) {
            throw new ImportException("Hãy chọn cột Mã vận đơn và cột Tên sản phẩm (hoặc SKU).");
        }
        List<List<String>> all = TabularReader.read(content, maxUncompressedBytes);
        if (mapping.headerRow() < 1 || mapping.headerRow() > all.size()) {
            throw new ImportException("Dòng tiêu đề không hợp lệ (file có " + all.size() + " dòng).");
        }
        List<String> headers = all.get(mapping.headerRow() - 1);
        boolean wantBuyers = mapping.saveBuyers();
        if (wantBuyers && mapping.columns().get(Field.BUYER_ID) == null && mapping.columns().get(Field.PHONE) == null) {
            throw new ImportException("Muốn lưu khách TikTok thì hãy chọn cột ID người mua (Buyer Username) hoặc cột số điện thoại.");
        }
        Map<Field, Integer> index = new EnumMap<>(Field.class);
        for (Map.Entry<Field, String> e : mapping.columns().entrySet()) {
            if (e.getKey().buyer() && !wantBuyers) {
                continue; // không tick lưu khách: cột người mua không được đọc
            }
            int i = indexOf(headers, e.getValue());
            if (i < 0) {
                throw new ImportException("Không thấy cột \"" + e.getValue() + "\" trong file. Hãy chọn lại.");
            }
            index.put(e.getKey(), i);
        }
        List<Item> items = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int total = 0;
        int noTracking = 0;
        int dups = 0;
        int errorCount = 0;
        List<TikTokBuyerService.Row> buyerRows = new ArrayList<>();
        int buyerSkipped = 0;
        int buyerCancelled = 0;
        int buyerMasked = 0;
        for (int r = mapping.headerRow(); r < all.size(); r++) {
            List<String> row = all.get(r);
            if (ImportService.isBlankRow(row)) {
                continue;
            }
            total++;
            int rowNumber = r + 1;
            String tracking = ImportService.normalizeCode(cell(row, index, Field.TRACKING_NO));
            if (wantBuyers) {
                // Khách TikTok (tùy chọn): chỉ ID, số điện thoại ĐẦY ĐỦ, mã đơn, mã vận đơn, giờ đặt. Không đọc tên, địa chỉ.
                if (TikTokBuyerService.cancelled(cell(row, index, Field.ORDER_STATUS))) {
                    buyerCancelled++;
                } else {
                    String rawPhone = cell(row, index, Field.PHONE);
                    java.util.Optional<String> phone = TikTokBuyerService.phone(rawPhone);
                    java.util.Optional<String> tid = TikTokBuyerService.tiktokId(cell(row, index, Field.BUYER_ID));
                    java.util.Optional<String> ref = TikTokBuyerService.orderRef(cell(row, index, Field.ORDER_NO))
                            .or(() -> TikTokBuyerService.orderRef(tracking));
                    if (phone.isEmpty() && !rawPhone.isBlank()) {
                        buyerMasked++; // số bị che hoặc không hợp lệ: không dùng, định danh bằng ID TikTok
                    }
                    if (ref.isEmpty() || (phone.isEmpty() && tid.isEmpty())) {
                        buyerSkipped++;
                    } else {
                        String trackingOrNull = tracking.isEmpty() || tracking.equals("-") ? null : tracking;
                        buyerRows.add(new TikTokBuyerService.Row(ref.get(), trackingOrNull, tid.orElse(null), phone.orElse(null),
                                ImportService.parseDate(cell(row, index, Field.ORDER_TIME))));
                    }
                }
            }
            String name = ImportService.clean(cell(row, index, Field.PRODUCT_NAME), MAX_NAME);
            String sku = ImportService.clean(cell(row, index, Field.SKU), MAX_SKU);
            String variation = ImportService.clean(cell(row, index, Field.VARIATION), MAX_VARIATION);
            if (tracking.isEmpty() || tracking.equals("-")) {
                noTracking++; // đơn chưa có vận đơn (chưa giao cho hãng, hoặc đã hủy): chưa nối được, bỏ qua
                continue;
            }
            if (name.isEmpty() && sku.isEmpty()) {
                errorCount++;
                addError(errors, rowNumber, "Dòng không có tên sản phẩm và cũng không có SKU.");
                continue;
            }
            String key = sku.isEmpty() ? "TEN:" + ProductGroup.fold(name) : sku;
            if (!seen.add(tracking + "\u0001" + key)) {
                dups++;
                continue;
            }
            items.add(new Item(rowNumber, tracking, key, sku, name.isEmpty() ? sku : name, variation));
        }
        if (total > maxRows) {
            throw new ImportException("File có quá nhiều dòng (tối đa " + maxRows + " dòng dữ liệu).");
        }
        return new Parsed(items, errors, errorCount, total, noTracking, dups, buyerRows, buyerSkipped, buyerCancelled, buyerMasked);
    }

    private static void addError(List<RowError> errors, int row, String message) {
        if (errors.size() < SAMPLE_ERRORS) {
            errors.add(new RowError(row, message));
        }
    }

    private static String cell(List<String> row, Map<Field, Integer> index, Field f) {
        Integer i = index.get(f);
        return i == null || i >= row.size() || row.get(i) == null ? "" : row.get(i).strip();
    }

    private static int indexOf(List<String> headers, String wanted) {
        String key = StatusKey.of(wanted);
        for (int i = 0; i < headers.size(); i++) {
            if (headers.get(i) != null && StatusKey.of(headers.get(i)).equals(key)) {
                return i;
            }
        }
        return -1;
    }

    private static int detectHeaderRow(List<List<String>> all) {
        for (int i = 0; i < Math.min(all.size(), 20); i++) {
            long filled = all.get(i).stream().filter(c -> c != null && !c.isBlank()).count();
            if (filled >= 3) {
                return i + 1;
            }
        }
        return 1;
    }

    // ================= báo cáo =================

    private Report report(Parsed p, Set<String> linked, Set<String> existingProducts, TikTokBuyerService.Result buyerResult) {
        Set<String> orders = new LinkedHashSet<>();
        Set<String> products = new LinkedHashSet<>();
        for (Item it : p.items()) {
            orders.add(it.trackingNo());
            products.add(it.productKey());
        }
        long newProducts = products.stream().filter(k -> !existingProducts.contains(k)).count();
        long linkedOrders = orders.stream().filter(linked::contains).count();
        return new Report(p.totalRows(), p.items().size(), p.errorCount(), p.withoutTracking(), p.duplicates(),
                orders.size(), (int) linkedOrders, products.size(), (int) newProducts, p.errors(),
                buyerResult == null ? null : new BuyerReport(buyerResult, p.buyerSkipped(), p.buyerCancelled(), p.buyerMasked()));
    }

    /** Mã vận đơn của file mà hệ thống đã có đơn (của bất kỳ hãng nào). */
    private Set<String> linked(List<Item> items) {
        Set<String> out = new LinkedHashSet<>();
        List<String> all = items.stream().map(Item::trackingNo).distinct().toList();
        for (int i = 0; i < all.size(); i += CHUNK) {
            out.addAll(jdbc.sql("SELECT DISTINCT tracking_no FROM shipment WHERE tracking_no = ANY(:t)")
                    .param("t", all.subList(i, Math.min(all.size(), i + CHUNK)).toArray(new String[0]))
                    .query(String.class).list());
        }
        return out;
    }

    private Set<String> existingProducts(List<Item> items) {
        Set<String> out = new LinkedHashSet<>();
        List<String> all = items.stream().map(Item::productKey).distinct().toList();
        for (int i = 0; i < all.size(); i += CHUNK) {
            out.addAll(jdbc.sql("SELECT product_key FROM tiktok_product WHERE product_key = ANY(:k)")
                    .param("k", all.subList(i, Math.min(all.size(), i + CHUNK)).toArray(new String[0]))
                    .query(String.class).list());
        }
        return out;
    }

    // ================= lô nhập =================

    private Staged load(long id, boolean lock) {
        return jdbc.sql("SELECT id, filename, status, file_content FROM import_batch WHERE id = :id AND kind = 'TIKTOK'"
                        + (lock ? " FOR UPDATE" : ""))
                .param("id", id)
                .query((rs, i) -> new Staged(rs.getLong("id"), rs.getString("filename"), rs.getString("status"),
                        rs.getBytes("file_content")))
                .optional().orElseThrow(() -> new ImportException("Không tìm thấy lô nhập."));
    }

    private static void requireOpen(Staged s) {
        if ("COMMITTED".equals(s.status())) {
            throw new ImportException("Lô nhập này đã được xác nhận trước đó. Hãy tải file lên lại nếu muốn nhập tiếp.");
        }
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
