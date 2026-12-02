package vn.shop.crm.geo;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Danh mục tỉnh/thành và xã/phường/đặc khu theo địa giới hai cấp từ 01/07/2025 (khoảng 34 tỉnh và 3.300 xã phường), nạp một lần từ tệp tài nguyên
 * {@code geo/vn-admin-units.json} (nguồn, phiên bản và giấy phép ở {@code geo/vn-admin-units.NOTICE.txt}).
 *
 * <p>Nằm hoàn toàn trong bộ nhớ, không có bảng cơ sở dữ liệu: dữ liệu địa giới đổi theo nghị quyết nên cập nhật bằng cách thay tệp, không bằng migration.
 * Chỉ ĐỌC; không có dữ liệu khách ở đây.
 */
public final class AdminUnits {

    /** Một xã/phường kèm tên đã chuẩn hóa (không dấu, chữ thường) tách thành từ để so khớp địa chỉ. */
    record WardEntry(AdminWard ward, String[] tokens, boolean needsPrefix) {
    }

    private static final String RESOURCE = "/geo/vn-admin-units.json";
    private static final String META = "/geo/vn-admin-units-meta.json";

    private final Map<String, AdminProvince> provinces;
    private final Map<String, List<WardEntry>> wardsByProvince;
    private final Map<String, AdminWard> wardsByCode;
    private final String datasetVersion;
    private final String latestDecree;

    private AdminUnits(Map<String, AdminProvince> provinces, Map<String, List<WardEntry>> wardsByProvince,
                       Map<String, AdminWard> wardsByCode, String datasetVersion, String latestDecree) {
        this.provinces = provinces;
        this.wardsByProvince = wardsByProvince;
        this.wardsByCode = wardsByCode;
        this.datasetVersion = datasetVersion;
        this.latestDecree = latestDecree;
    }

    private static final class Holder {
        static final AdminUnits INSTANCE = load();
    }

    /** Bộ dữ liệu dùng chung của ứng dụng; nạp lần đầu khi cần. Tệp hỏng thì ném lỗi ngay (test bắt được). */
    public static AdminUnits standard() {
        return Holder.INSTANCE;
    }

    static AdminUnits load() {
        JsonMapper json = JsonMapper.builder().build();
        try (InputStream in = AdminUnits.class.getResourceAsStream(RESOURCE);
             InputStream metaIn = AdminUnits.class.getResourceAsStream(META)) {
            if (in == null || metaIn == null) {
                throw new IllegalStateException("Thiếu tệp danh mục hành chính " + RESOURCE);
            }
            JsonNode root = json.readTree(in);
            JsonNode meta = json.readTree(metaIn);
            Map<String, AdminProvince> provinces = new LinkedHashMap<>();
            Map<String, List<WardEntry>> byProvince = new HashMap<>();
            Map<String, AdminWard> byCode = new HashMap<>();
            for (JsonNode p : root) {
                AdminProvince province = new AdminProvince(p.get("Code").asString(), stripPrefix(p.get("FullName").asString()), p.get("FullName").asString());
                if (provinces.put(province.code(), province) != null) {
                    throw new IllegalStateException("Trùng mã tỉnh " + province.code());
                }
                List<WardEntry> entries = new ArrayList<>();
                for (JsonNode w : p.get("Wards")) {
                    AdminWard ward = parseWard(w, province.code());
                    if (byCode.put(ward.code(), ward) != null) {
                        throw new IllegalStateException("Trùng mã xã phường " + ward.code());
                    }
                    String[] tokens = AddressText.tokens(ward.name());
                    entries.add(new WardEntry(ward, tokens, needsPrefix(tokens)));
                }
                byProvince.put(province.code(), Collections.unmodifiableList(entries));
            }
            return new AdminUnits(Collections.unmodifiableMap(provinces), Collections.unmodifiableMap(byProvince),
                    Collections.unmodifiableMap(byCode), meta.get("DatasetVersion").asString(), meta.get("LatestDecree").asString());
        } catch (IOException e) {
            throw new IllegalStateException("Không đọc được danh mục hành chính", e);
        }
    }

    private static AdminWard parseWard(JsonNode w, String provinceCode) {
        String full = w.get("FullName").asString().strip();
        String plain = AddressText.plain(full);
        AdminWard.Kind kind;
        int skip;
        if (plain.startsWith("phuong ")) {
            kind = AdminWard.Kind.PHUONG;
            skip = 1;
        } else if (plain.startsWith("xa ")) {
            kind = AdminWard.Kind.XA;
            skip = 1;
        } else if (plain.startsWith("dac khu ")) {
            kind = AdminWard.Kind.DAC_KHU;
            skip = 2;
        } else {
            throw new IllegalStateException("Tên xã phường lạ: " + full);
        }
        // tên hiển thị giữ nguyên chữ có dấu của nguồn, bỏ từ loại đứng đầu
        String[] words = full.split("\\s+");
        String name = String.join(" ", Arrays.copyOfRange(words, skip, words.length));
        String postal = w.has("PostalCode") && !w.get("PostalCode").isNull() ? w.get("PostalCode").asString() : null;
        return new AdminWard(w.get("Code").asString(), name, full, provinceCode, kind, postal);
    }

    /** Tên một chữ quá ngắn hoặc chỉ là số ("Phường 1", "Xã An") dễ trùng số nhà, tên đường: chỉ nhận khi có "phường/xã" đứng trước. */
    private static boolean needsPrefix(String[] tokens) {
        if (tokens.length == 0) {
            return true;
        }
        if (tokens.length > 1) {
            return false;
        }
        String t = tokens[0];
        return t.length() <= 3 || t.chars().allMatch(Character::isDigit);
    }

    private static String stripPrefix(String fullName) {
        String s = fullName.strip();
        for (String p : new String[]{"Thành phố ", "Tỉnh "}) {
            if (s.startsWith(p)) {
                return s.substring(p.length());
            }
        }
        return s;
    }

    public List<AdminProvince> provinces() {
        return List.copyOf(provinces.values());
    }

    public Optional<AdminProvince> province(String code) {
        return Optional.ofNullable(code == null ? null : provinces.get(code));
    }

    public List<AdminWard> wardsOf(String provinceCode) {
        List<WardEntry> list = wardsByProvince.get(provinceCode);
        return list == null ? List.of() : list.stream().map(WardEntry::ward).toList();
    }

    public Optional<AdminWard> ward(String code) {
        return Optional.ofNullable(code == null ? null : wardsByCode.get(code));
    }

    public int wardCount() {
        return wardsByCode.size();
    }

    /** Phiên bản bộ dữ liệu nguồn (ví dụ "v5.2.0"). Ghi vào đơn khi cần biết đơn dùng danh mục nào. */
    public String datasetVersion() {
        return datasetVersion;
    }

    /** Nghị quyết mới nhất mà bộ dữ liệu đã phản ánh. */
    public String latestDecree() {
        return latestDecree;
    }

    List<WardEntry> entriesOf(String provinceCode) {
        return wardsByProvince.getOrDefault(provinceCode, List.of());
    }
}
