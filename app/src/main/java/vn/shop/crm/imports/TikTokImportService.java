package vn.shop.crm.imports;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.common.PhoneHash;
import vn.shop.crm.common.PhoneNormalizer;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.shipping.StatusKey;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Nhập file đơn hàng xuất từ TikTok Seller Center (Đơn hàng, Xuất) để biết mỗi vận đơn mua SẢN PHẨM nào (chủ dự án chốt 09/12/2026,
 * phương án B) và, từ 11/12/2026, để TẠO KHÁCH từ người mua. Nối với đơn J&amp;T/Viettel Post đã có bằng MÃ VẬN ĐƠN; từ đó nhóm hàng lấy theo
 * sản phẩm TikTok (đã duyệt ở trang "Nhóm hàng") thay vì đoán theo chữ bố mẹ tự gõ.
 *
 * <p>Quy tắc an toàn: file TikTok có tên, số điện thoại, địa chỉ và tên tài khoản người mua, nhưng hệ thống CHỈ đọc các cột người dùng chọn.
 * Bốn cột sản phẩm (mã vận đơn, tên sản phẩm, SKU, phân loại hàng) luôn có; các cột người mua (ID tài khoản TikTok, tên và số điện thoại người
 * nhận, tỉnh, quận, địa chỉ) chỉ được đọc khi được chọn, và chỉ để tạo hoặc ghép khách (không vào bảng sản phẩm, nhật ký hay báo lỗi). Sau khi xác
 * nhận nhập thì xóa nội dung file gốc.
 *
 * <p>Khách: chỉ lấy từ dòng ĐÃ có mã vận đơn (đơn đã giao cho hãng; đơn hủy hoặc chưa giao không tạo khách). TikTok che số điện thoại (ô có dấu
 * sao) nên số không đủ chữ số thật bị bỏ; khi đó khách được định danh bằng ID tài khoản TikTok. Thứ tự ghép: (1) vận đơn đã có đơn J&amp;T/Viettel Post
 * thì dùng khách của đơn đó, (2) số điện thoại thật trùng một khách, (3) ID TikTok trùng một khách. Không có chỗ khớp thì tạo khách mới: có số thì
 * khách theo số, không thì khách chỉ có ID TikTok. Khách chỉ có ID TikTok KHÔNG BAO GIỜ được mời, nhắn Zalo hay xếp nhóm (cơ sở dữ liệu khóa ở nhóm
 * "chưa có đơn giao thành công"). Không bao giờ ghi đè tên, địa chỉ hay số điện thoại đã có của khách J&amp;T/Viettel Post. File này không tạo đơn
 * và không đổi trạng thái đơn.
 */
@Service
public class TikTokImportService {

    /** Các cột cần lấy từ file TikTok, kèm từ khóa để đoán cột (chỉ gợi ý, người dùng luôn xác nhận được). */
    public enum Field {
        TRACKING_NO("Mã vận đơn (trùng với mã vận đơn J&T/Viettel Post)", true, false,
                List.of("tracking id", "tracking number", "tracking no", "ma van don", "tracking", "van don"), List.of()),
        PRODUCT_NAME("Tên sản phẩm", true, false,
                List.of("product name", "ten san pham", "san pham", "item name"), List.of()),
        SKU("SKU của sản phẩm (nên chọn SKU người bán)", false, false,
                List.of("seller sku", "sku nguoi ban", "ma sku nguoi ban", "sku id", "ma sku", "sku"), List.of()),
        VARIATION("Phân loại hàng (màu, cỡ...)", false, false,
                List.of("variation", "phan loai hang", "phan loai"), List.of()),
        // Cột người mua: chỉ đọc khi được chọn, để tạo hoặc ghép khách.
        BUYER_ID("ID tài khoản TikTok của người mua (Buyer Username)", false, true,
                List.of("buyer username", "ten nguoi dung cua nguoi mua", "ten nguoi dung nguoi mua", "ten tai khoan nguoi mua",
                        "tai khoan nguoi mua", "username"),
                List.of("message", "tin nhan", "ghi chu", "note")),
        BUYER_NAME("Tên người nhận", false, true,
                List.of("recipient", "recipient name", "ten nguoi nhan", "nguoi nhan"),
                List.of("phone", "dien thoai", "address", "dia chi", "sdt")),
        BUYER_PHONE("Số điện thoại người nhận (TikTok thường che số: số bị che sẽ bỏ qua)", false, true,
                List.of("phone #", "phone", "so dien thoai", "dien thoai", "sdt"),
                List.of("address", "dia chi")),
        PROVINCE("Tỉnh/Thành phố của người nhận", false, true,
                List.of("province", "tinh/thanh pho", "tinh thanh pho", "tinh/thanh"), List.of("address")),
        DISTRICT("Quận/Huyện của người nhận", false, true,
                List.of("district", "quan/huyen", "quan huyen", "huyen"), List.of("address")),
        ADDRESS("Địa chỉ chi tiết của người nhận", false, true,
                List.of("detail address", "dia chi chi tiet", "address", "dia chi"), List.of("email"));

        private final String label;
        private final boolean required;
        private final boolean buyer;
        private final List<String> synonyms;
        private final List<String> rejects;

        Field(String label, boolean required, boolean buyer, List<String> synonyms, List<String> rejects) {
            this.label = label;
            this.required = required;
            this.buyer = buyer;
            this.synonyms = synonyms;
            this.rejects = rejects;
        }

        public String label() {
            return label;
        }

        public boolean required() {
            return required;
        }

        /** Cột thuộc về người mua (chỉ đọc để tạo khách, người dùng có thể để trống). */
        public boolean buyer() {
            return buyer;
        }
    }

    public record Mapping(int headerRow, Map<Field, String> columns) {
    }

    public record FileView(long id, String filename, String status, int headerRow, List<String> headers,
                           List<List<String>> sampleRows, Map<Field, String> suggested) {
        public boolean committed() {
            return "COMMITTED".equals(status);
        }
    }

    public record RowError(int rowNumber, String message) implements java.io.Serializable {
    }

    public record Report(int totalRows, int validRows, int errorRows, int withoutTracking, int duplicatesInFile,
                         int orders, int linkedOrders, int products, int newProducts,
                         List<RowError> sampleErrors, Customers customers) implements java.io.Serializable {
        public int unlinkedOrders() {
            return orders - linkedOrders;
        }
    }

    /**
     * Kết quả phần khách của lần nhập (null khi không chọn cột người mua). {@code buyers}: số người mua khác nhau trong file có ID hoặc số;
     * {@code matched}: ghép được vào khách đã có; {@code created}: khách mới có số điện thoại; {@code createdIdOnly}: khách mới chỉ có ID TikTok;
     * {@code idAdded}: khách đã có được ghi thêm ID TikTok; {@code conflicts}: không ghép được vì ID đã thuộc khách khác (giữ nguyên, không đoán);
     * {@code noIdentity}: dòng có mã vận đơn nhưng không có ID lẫn số điện thoại thật nên không tạo khách.
     */
    public record Customers(int buyers, int matched, int created, int createdIdOnly, int idAdded, int conflicts,
                            int noIdentity) implements java.io.Serializable {
    }

    public record Past(long id, String filename, java.time.OffsetDateTime committedAt, int validRows) {
    }

    /** Một dòng hàng đã đọc: chỉ mã vận đơn và thông tin sản phẩm. */
    private record Item(int rowNumber, String trackingNo, String productKey, String sku, String name, String variation) {
    }

    /** Người mua của một dòng đơn đã có mã vận đơn: ID TikTok (chữ thường) và/hoặc số điện thoại thật (E.164); tên, địa chỉ nếu không bị che. */
    private record Buyer(String trackingNo, String tiktokId, String phone, String name, String address) {
    }

    private record Parsed(List<Item> items, List<RowError> errors, int errorCount, int totalRows, int withoutTracking,
                          int duplicates, List<Buyer> buyers, boolean buyerColumns, int noIdentity) {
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
    private final int maxRows;
    private final long maxUncompressedBytes;

    public TikTokImportService(JdbcClient jdbc, @Value("${app.imports.max-rows:50000}") int maxRows,
                               @Value("${app.imports.max-uncompressed-bytes:104857600}") long maxUncompressedBytes) {
        this.jdbc = jdbc;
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

    /** Cột sản phẩm không bao giờ chọn nhầm cột người mua; cột người mua loại các cột lẫn nghĩa (ví dụ tin nhắn của người mua). */
    private static boolean rejected(Field f, String headerKey) {
        if (f.buyer) {
            return f.rejects.stream().anyMatch(headerKey::contains);
        }
        return isBuyerColumn(headerKey);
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
        return report(parsed, linked(parsed.items()), existingProducts(parsed.items()),
                parsed.buyerColumns() ? customers(parsed, false) : null);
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
        Customers customers = parsed.buyerColumns() ? customers(parsed, true) : null;
        Report report = report(parsed, linked, existing, customers);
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
        Map<Field, Integer> index = new EnumMap<>(Field.class);
        for (Map.Entry<Field, String> e : mapping.columns().entrySet()) {
            int i = indexOf(headers, e.getValue());
            if (i < 0) {
                throw new ImportException("Không thấy cột \"" + e.getValue() + "\" trong file. Hãy chọn lại.");
            }
            index.put(e.getKey(), i);
        }
        boolean buyerColumns = index.containsKey(Field.BUYER_ID) || index.containsKey(Field.BUYER_PHONE);
        Set<Buyer> buyers = new LinkedHashSet<>();
        int noIdentity = 0;
        List<Item> items = new ArrayList<>();
        List<RowError> errors = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int total = 0;
        int noTracking = 0;
        int dups = 0;
        int errorCount = 0;
        for (int r = mapping.headerRow(); r < all.size(); r++) {
            List<String> row = all.get(r);
            if (ImportService.isBlankRow(row)) {
                continue;
            }
            total++;
            int rowNumber = r + 1;
            String tracking = ImportService.normalizeCode(cell(row, index, Field.TRACKING_NO));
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
            if (buyerColumns) {
                Buyer buyer = buyer(row, index, tracking);
                if (buyer == null) {
                    noIdentity++; // có vận đơn nhưng không có ID TikTok lẫn số điện thoại thật (TikTok che số): không tạo được khách
                } else {
                    buyers.add(buyer);
                }
            }
        }
        if (total > maxRows) {
            throw new ImportException("File có quá nhiều dòng (tối đa " + maxRows + " dòng dữ liệu).");
        }
        return new Parsed(items, errors, errorCount, total, noTracking, dups, new ArrayList<>(buyers), buyerColumns, noIdentity);
    }

    // ================= khách từ người mua =================

    /**
     * Đọc người mua của một dòng (chỉ các cột người dùng đã chọn). ID TikTok: bỏ "@", chữ thường, không chứa dấu cách hay dấu sao. Số điện thoại: chỉ
     * nhận số thật (TikTok che số bằng dấu sao thì bỏ), chuẩn hóa như số của đơn J&amp;T. Tên và địa chỉ bị che (có dấu sao) thì bỏ. Không có ID lẫn
     * số thật thì trả null.
     */
    private static Buyer buyer(List<String> row, Map<Field, Integer> index, String tracking) {
        String tid = tiktokId(cell(row, index, Field.BUYER_ID));
        String phone = realPhone(cell(row, index, Field.BUYER_PHONE));
        if (tid == null && phone == null) {
            return null;
        }
        String name = unmasked(cell(row, index, Field.BUYER_NAME), 200);
        List<String> parts = new ArrayList<>();
        for (Field f : List.of(Field.ADDRESS, Field.DISTRICT, Field.PROVINCE)) {
            String part = unmasked(cell(row, index, f), 200);
            if (part != null) {
                parts.add(part);
            }
        }
        String address = parts.isEmpty() ? null : String.join(", ", parts);
        if (address != null && address.length() > 400) {
            address = address.substring(address.length() - 400); // giữ phần cuối (quận, tỉnh)
        }
        return new Buyer(tracking, tid, phone, name, address);
    }

    static String tiktokId(String raw) {
        String v = ImportService.clean(raw, 100);
        if (v.startsWith("@")) {
            v = v.substring(1).strip();
        }
        if (v.isEmpty() || v.equals("-") || v.contains("*") || v.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        return v.toLowerCase(Locale.ROOT);
    }

    static String realPhone(String raw) {
        if (raw == null || raw.isBlank() || raw.contains("*")) {
            return null;
        }
        return PhoneNormalizer.toE164(ImportService.clean(raw, 40)).orElse(null);
    }

    private static String unmasked(String raw, int max) {
        String v = ImportService.clean(raw, max);
        return v.isEmpty() || v.equals("-") || v.contains("*") ? null : v;
    }

    /** Một khách đã có (hoặc sẽ tạo) khi ghép: theo mã khách, số điện thoại và ID TikTok hiện có. */
    private static final class Cust {
        long id;
        String phone;
        String tid;
        boolean hasNote;
        boolean touched;

        Cust(long id, String phone, String tid, boolean hasNote) {
            this.id = id;
            this.phone = phone;
            this.tid = tid;
            this.hasNote = hasNote;
        }
    }

    /**
     * Tạo hoặc ghép khách từ các người mua trong file; {@code apply} false thì chỉ đếm (xem trước), true thì ghi (trong giao dịch của lần xác nhận).
     * Thứ tự ghép: khách của đơn J&amp;T/Viettel Post cùng mã vận đơn, rồi số điện thoại thật, rồi ID TikTok. Không có thì tạo mới. KHÔNG ghi đè tên,
     * địa chỉ hay số của khách đã có (chỉ điền chỗ trống), KHÔNG bao giờ xóa khách có số điện thoại; chỉ bỏ bản ghi "chỉ có ID TikTok" khi nó trùng
     * một khách có số và không có ghi chú.
     */
    private Customers customers(Parsed parsed, boolean apply) {
        // Số đã bị chủ shop xóa bị khóa vĩnh viễn: không tạo lại khách, không gắn lại số đó (giống nhập đơn J&T và đối soát).
        Set<String> erasedHashes = new HashSet<>(jdbc.sql("SELECT phone_hash FROM suppression WHERE reason = 'ERASED'")
                .query(String.class).list());
        List<Buyer> buyers = new ArrayList<>();
        int skippedErased = 0;
        for (Buyer b : parsed.buyers()) {
            if (b.phone() != null && erasedHashes.contains(PhoneHash.of(b.phone()))) {
                if (b.tiktokId() == null) {
                    skippedErased++;
                    continue;
                }
                b = new Buyer(b.trackingNo(), b.tiktokId(), null, b.name(), b.address());
            }
            buyers.add(b);
        }
        Map<String, String> shipPhone = new HashMap<>();
        Set<String> trackings = new LinkedHashSet<>();
        Set<String> phones = new LinkedHashSet<>();
        Set<String> tids = new LinkedHashSet<>();
        for (Buyer b : buyers) {
            trackings.add(b.trackingNo());
            if (b.phone() != null) {
                phones.add(b.phone());
            }
            if (b.tiktokId() != null) {
                tids.add(b.tiktokId());
            }
        }
        List<String> trackingList = List.copyOf(trackings);
        for (int i = 0; i < trackingList.size(); i += CHUNK) {
            jdbc.sql("SELECT tracking_no, receiver_phone FROM shipment WHERE tracking_no = ANY(:t)")
                    .param("t", trackingList.subList(i, Math.min(trackingList.size(), i + CHUNK)).toArray(new String[0]))
                    .query((rs, n) -> Map.entry(rs.getString("tracking_no"), rs.getString("receiver_phone")))
                    .list().forEach(e -> shipPhone.putIfAbsent(e.getKey(), e.getValue()));
        }
        phones.addAll(shipPhone.values());

        Map<Long, Cust> byId = new HashMap<>();
        Map<String, Cust> byPhone = new HashMap<>();
        Map<String, Cust> byTid = new HashMap<>();
        loadCustomers("c.phone", List.copyOf(phones), byId, byPhone, byTid);
        loadCustomers("c.tiktok_id", List.copyOf(tids), byId, byPhone, byTid);

        Set<String> identities = new HashSet<>();
        Set<Cust> matchedSet = new HashSet<>();
        Set<Cust> createdSet = new HashSet<>();
        Set<String> conflictIds = new HashSet<>();
        int created = 0;
        int createdIdOnly = 0;
        int idAdded = 0;
        long fakeId = -1;
        for (Buyer b : buyers) {
            identities.add(b.tiktokId() != null ? "T:" + b.tiktokId() : "P:" + b.phone());
            Cust target = null;
            String shipOwner = shipPhone.get(b.trackingNo());
            if (shipOwner != null) {
                target = byPhone.get(shipOwner);
            }
            if (target == null && b.phone() != null) {
                target = byPhone.get(b.phone());
            }
            if (target == null && b.tiktokId() != null) {
                target = byTid.get(b.tiktokId());
            }
            if (target == null) {
                boolean withPhone = b.phone() != null;
                Cust c = new Cust(fakeId--, withPhone ? b.phone() : null, b.tiktokId(), false);
                if (apply) {
                    c.id = insertCustomer(b, withPhone);
                }
                c.touched = true;
                createdSet.add(c);
                byId.put(c.id, c);
                if (withPhone) {
                    created++;
                    byPhone.put(b.phone(), c);
                } else {
                    createdIdOnly++;
                }
                if (b.tiktokId() != null) {
                    byTid.put(b.tiktokId(), c);
                }
                continue;
            }
            if (!createdSet.contains(target)) {
                matchedSet.add(target);
            }
            boolean attachTid = false;
            if (b.tiktokId() != null && target.tid == null) {
                Cust owner = byTid.get(b.tiktokId());
                if (owner == null) {
                    attachTid = true;
                } else if (owner != target && owner.phone == null && !owner.hasNote) {
                    // bản ghi "chỉ có ID TikTok" trùng một khách có số: gộp vào khách có số rồi bỏ bản ghi trống
                    if (apply) {
                        jdbc.sql("DELETE FROM customer WHERE id = :id AND phone IS NULL").param("id", owner.id).update();
                    }
                    byTid.remove(b.tiktokId());
                    byId.remove(owner.id);
                    attachTid = true;
                } else if (owner != target) {
                    conflictIds.add(b.tiktokId()); // ID này đã thuộc khách khác (có số hoặc có ghi chú): giữ nguyên, không đoán
                }
            }
            boolean addPhone = target.phone == null && b.phone() != null && byPhone.get(b.phone()) == null;
            if (attachTid) {
                target.tid = b.tiktokId();
                byTid.put(b.tiktokId(), target);
                idAdded++;
            }
            if (addPhone) {
                target.phone = b.phone();
                byPhone.put(b.phone(), target);
            }
            if (apply && (!target.touched || attachTid || addPhone)) {
                updateCustomer(target.id, b, attachTid, addPhone);
            }
            target.touched = true;
        }
        return new Customers(identities.size(), matchedSet.size(), created, createdIdOnly, idAdded, conflictIds.size(),
                parsed.noIdentity() + skippedErased);
    }

    private void loadCustomers(String column, List<String> values, Map<Long, Cust> byId, Map<String, Cust> byPhone,
                               Map<String, Cust> byTid) {
        for (int i = 0; i < values.size(); i += CHUNK) {
            String[] chunk = values.subList(i, Math.min(values.size(), i + CHUNK)).toArray(new String[0]);
            jdbc.sql("SELECT c.id, c.phone, c.tiktok_id, "
                            + "EXISTS (SELECT 1 FROM customer_note n WHERE n.customer_id = c.id) AS has_note "
                            + "FROM customer c WHERE " + column + " = ANY(:v)")
                    .param("v", chunk)
                    .query((rs, n) -> new Cust(rs.getLong("id"), rs.getString("phone"), rs.getString("tiktok_id"),
                            rs.getBoolean("has_note")))
                    .list().forEach(c -> {
                        Cust known = byId.putIfAbsent(c.id, c);
                        Cust use = known != null ? known : c;
                        if (use.phone != null) {
                            byPhone.put(use.phone, use);
                        }
                        if (use.tid != null) {
                            byTid.put(use.tid, use);
                        }
                    });
        }
    }

    private long insertCustomer(Buyer b, boolean withPhone) {
        return jdbc.sql("""
                        INSERT INTO customer (phone, name, address, segment, successful_purchases, needs_review, review_reasons,
                                              calculated_at, calc_version, province, geo_version, tiktok_id, tiktok_seen_at)
                        VALUES (:phone, :name, :address, 'NO_SUCCESSFUL_PURCHASE', 0, FALSE, '', now(), :calc, :province, :geo,
                                :tid, now())
                        RETURNING id""")
                .param("phone", withPhone ? b.phone() : null, java.sql.Types.VARCHAR)
                .param("name", b.name(), java.sql.Types.VARCHAR).param("address", b.address(), java.sql.Types.VARCHAR)
                .param("calc", vn.shop.crm.customers.CustomerService.CALC_VERSION)
                .param("province", province(b.address()), java.sql.Types.VARCHAR)
                .param("geo", vn.shop.crm.geo.VnGeo.VERSION)
                .param("tid", b.tiktokId(), java.sql.Types.VARCHAR)
                .query(Long.class).single();
    }

    /** Chỉ điền chỗ trống của khách đã có (tên, địa chỉ, tỉnh), ghi nguồn TikTok, thêm ID TikTok hoặc số điện thoại thật nếu khách chưa có. */
    private void updateCustomer(long id, Buyer b, boolean attachTid, boolean addPhone) {
        jdbc.sql("""
                        UPDATE customer SET tiktok_seen_at = COALESCE(tiktok_seen_at, now()),
                            tiktok_id = CASE WHEN :attachTid THEN :tid ELSE tiktok_id END,
                            phone = CASE WHEN :addPhone THEN :phone ELSE phone END,
                            name = COALESCE(NULLIF(name, ''), :name),
                            address = COALESCE(NULLIF(address, ''), :address),
                            province = COALESCE(province, CAST(:province AS TEXT))
                        WHERE id = :id""")
                .param("attachTid", attachTid).param("tid", b.tiktokId(), java.sql.Types.VARCHAR)
                .param("addPhone", addPhone).param("phone", b.phone(), java.sql.Types.VARCHAR)
                .param("name", b.name(), java.sql.Types.VARCHAR).param("address", b.address(), java.sql.Types.VARCHAR)
                .param("province", province(b.address()), java.sql.Types.VARCHAR)
                .param("id", id).update();
    }

    private static String province(String address) {
        return vn.shop.crm.geo.VnGeo.detect(address).map(vn.shop.crm.geo.Province::code).orElse(null);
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

    private Report report(Parsed p, Set<String> linked, Set<String> existingProducts, Customers customers) {
        Set<String> orders = new LinkedHashSet<>();
        Set<String> products = new LinkedHashSet<>();
        for (Item it : p.items()) {
            orders.add(it.trackingNo());
            products.add(it.productKey());
        }
        long newProducts = products.stream().filter(k -> !existingProducts.contains(k)).count();
        long linkedOrders = orders.stream().filter(linked::contains).count();
        return new Report(p.totalRows(), p.items().size(), p.errorCount(), p.withoutTracking(), p.duplicates(),
                orders.size(), (int) linkedOrders, products.size(), (int) newProducts, p.errors(), customers);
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
