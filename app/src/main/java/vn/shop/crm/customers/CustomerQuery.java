package vn.shop.crm.customers;

import vn.shop.crm.geo.GeoArea;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Bộ lọc, sắp xếp và trang của danh sách khách. Toàn bộ trạng thái nằm trong địa chỉ trang (URL), đọc lỏng tay: giá
 * trị lạ bị bỏ qua chứ không báo lỗi. {@link #params()} cho ra đúng các tham số đã hợp lệ để dựng lại đường dẫn.
 */
public record CustomerQuery(Set<Segment> segments, boolean review, String q, List<String> areas,
                            String phone, String name, String address,
                            Integer buyFrom, Integer buyTo, LocalDate lastFrom, LocalDate lastTo,
                            Set<Approval> approvals, Set<Invite> invites, Set<NoteFilter> notes, Set<Source> sources,
                            Set<Messaged> messageds, SortKey sort, boolean desc, int page) {

    /** Trạng thái duyệt mời; mã lưu trong URL, nhãn khớp chữ hiện trong bảng. */
    public enum Approval {
        REVIEW("Cần kiểm tra"), PENDING("Chờ duyệt"), ELIGIBLE("Đã duyệt"), BLOCKED("Đã chặn"), REFUSED("Đã từ chối");

        private final String label;

        Approval(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Tình trạng lời mời của khách. */
    public enum Invite {
        NONE("Chưa mời", null), READY("Chưa gửi", "READY"), SENT("Đã gửi", "SENT"), CLICKED("Đã bấm link", "CLICKED"),
        FRIENDED("Đã kết bạn", "FRIENDED"), JOINED("Đã vào nhóm", "JOINED"), CANCELLED("Đã hủy", "CANCELLED");

        private final String label;
        private final String dbStatus;

        Invite(String label, String dbStatus) {
            this.label = label;
            this.dbStatus = dbStatus;
        }

        public String label() {
            return label;
        }

        /** Trạng thái trong bảng lời mời; null với "Chưa mời". */
        public String dbStatus() {
            return dbStatus;
        }
    }

    /** Khách từ đâu: hãng vận chuyển có đơn của khách, TikTok (có trong file đơn TikTok), hoặc chưa có số điện thoại (chỉ có ID TikTok). */
    public enum Source {
        JT("J&T"), VTP("Viettel Post"), TIKTOK("TikTok"), NO_PHONE("Chưa có số điện thoại");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Đã nhắn cho khách chưa: có Tin 1 đã gửi (lời mời có giờ gửi) hay chưa. */
    public enum Messaged {
        YES("Đã nhắn"), NO("Chưa nhắn");

        private final String label;

        Messaged(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public enum NoteFilter {
        HAS("Có ghi chú"), NONE("Chưa có ghi chú");

        private final String label;

        NoteFilter(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** Cột có thể sắp xếp; {@code param} là giá trị tham số {@code sort} trong URL. */
    public enum SortKey {
        PHONE("phone"), NAME("name"), ADDRESS("address"), AREA("area"), PURCHASES("purchases"), LAST("last"),
        SEGMENT("segment"), APPROVAL("approval"), INVITE("invite"), NOTE("note"), SOURCE("source"), MESSAGED("messaged");

        private final String param;

        SortKey(String param) {
            this.param = param;
        }

        public String param() {
            return param;
        }

        static Optional<SortKey> of(String param) {
            for (SortKey k : values()) {
                if (k.param.equals(param)) {
                    return Optional.of(k);
                }
            }
            return Optional.empty();
        }
    }

    /** Tham số lọc của từng cột (khóa cột = giá trị {@code sort} của cột đó). */
    private static final Map<String, List<String>> COLUMN_PARAMS = Map.ofEntries(
            Map.entry("phone", List.of("phone")), Map.entry("name", List.of("name")), Map.entry("address", List.of("address")),
            Map.entry("area", List.of("area")), Map.entry("purchases", List.of("buyFrom", "buyTo")),
            Map.entry("last", List.of("lastFrom", "lastTo")), Map.entry("approval", List.of("approval")),
            Map.entry("invite", List.of("invite")), Map.entry("note", List.of("note")),
            Map.entry("source", List.of("source")), Map.entry("messaged", List.of("messaged")));

    private static final int MAX_TEXT = 100;

    public static CustomerQuery empty() {
        return parse(Map.of());
    }

    /** Dựng nhanh cho các chỗ gọi cũ (không lọc theo cột, sắp xếp mặc định: mới mua nhất trước). */
    public static CustomerQuery of(Segment segment, boolean review, String area, String q, int page) {
        Map<String, String> p = new LinkedHashMap<>();
        if (segment != null) {
            p.put("segment", segment.name());
        }
        p.put("review", String.valueOf(review));
        if (area != null) {
            p.put("area", area);
        }
        if (q != null) {
            p.put("q", q);
        }
        p.put("page", String.valueOf(page));
        return parse(p);
    }

    public static CustomerQuery parse(Map<String, String> raw) {
        boolean review = "true".equals(raw.get("review"));
        Integer buyFrom = intOf(raw.get("buyFrom"));
        Integer buyTo = intOf(raw.get("buyTo"));
        if (buyFrom != null && buyTo != null && buyFrom > buyTo) {
            Integer t = buyFrom;
            buyFrom = buyTo;
            buyTo = t;
        }
        LocalDate lastFrom = dateOf(raw.get("lastFrom"));
        LocalDate lastTo = dateOf(raw.get("lastTo"));
        if (lastFrom != null && lastTo != null && lastFrom.isAfter(lastTo)) {
            LocalDate t = lastFrom;
            lastFrom = lastTo;
            lastTo = t;
        }
        SortKey sort = SortKey.of(raw.get("sort")).orElse(null);
        boolean desc = sort != null && "desc".equals(raw.get("dir"));
        int page = 1;
        try {
            page = Math.max(1, Integer.parseInt(raw.getOrDefault("page", "1").strip()));
        } catch (NumberFormatException ignored) {
            // trang sai thì về trang 1
        }
        return new CustomerQuery(enumSet(Segment.class, raw.get("segment"), true), review, text(raw.get("q")),
                areaList(raw.get("area"), raw.get("areaAdd")),
                text(raw.get("phone")), text(raw.get("name")), text(raw.get("address")),
                buyFrom, buyTo, lastFrom, lastTo,
                enumSet(Approval.class, raw.get("approval"), true), enumSet(Invite.class, raw.get("invite"), true),
                enumSet(NoteFilter.class, raw.get("note"), true), enumSet(Source.class, raw.get("source"), false),
                enumSet(Messaged.class, raw.get("messaged"), true), sort, desc, page);
    }

    /** Phân loại khi đúng MỘT loại được chọn (để chọn các cột của bảng); chọn nhiều loại hoặc không chọn thì null. */
    public Segment singleSegment() {
        return segments.size() == 1 ? segments.iterator().next() : null;
    }

    /** Các mã đang chọn của một tham số lọc (rỗng nếu không lọc). */
    public List<String> values(String key) {
        String v = params().get(key);
        return v == null ? List.of() : List.of(v.split(","));
    }

    /** Bật hoặc tắt một giá trị của tham số nhiều giá trị (bấm lần nữa thì bỏ). */
    public CustomerQuery toggle(String key, String code) {
        List<String> cur = new ArrayList<>(values(key));
        if (!cur.remove(code)) {
            cur.add(code);
        }
        return with(key, String.join(",", cur));
    }

    /** Bỏ riêng một giá trị khỏi tham số nhiều giá trị. */
    public CustomerQuery withoutValue(String key, String code) {
        List<String> cur = new ArrayList<>(values(key));
        cur.remove(code);
        return with(key, String.join(",", cur));
    }

    /** Bỏ riêng sắp xếp (về thứ tự mặc định). */
    public CustomerQuery withoutSort() {
        return without("sort", "dir");
    }

    /** Sắp xếp đang dùng; mặc định mới mua nhất trước. */
    public SortKey effectiveSort() {
        return sort == null ? SortKey.LAST : sort;
    }

    public boolean effectiveDesc() {
        return sort == null || desc;
    }

    /** Các tham số hợp lệ, theo thứ tự cố định; chỉ có giá trị đã dùng. */
    public Map<String, String> params() {
        Map<String, String> p = new LinkedHashMap<>();
        put(p, "segment", join(segments));
        put(p, "review", review ? "true" : null);
        put(p, "q", q);
        put(p, "area", areas.isEmpty() ? null : String.join(",", areas));
        put(p, "phone", phone);
        put(p, "name", name);
        put(p, "address", address);
        put(p, "buyFrom", buyFrom == null ? null : buyFrom.toString());
        put(p, "buyTo", buyTo == null ? null : buyTo.toString());
        put(p, "lastFrom", lastFrom == null ? null : lastFrom.toString());
        put(p, "lastTo", lastTo == null ? null : lastTo.toString());
        put(p, "approval", join(approvals));
        put(p, "invite", join(invites));
        put(p, "note", join(notes));
        put(p, "source", join(sources));
        put(p, "messaged", join(messageds));
        if (sort != null) {
            p.put("sort", sort.param());
            p.put("dir", desc ? "desc" : "asc");
        }
        if (page > 1) {
            p.put("page", String.valueOf(page));
        }
        return p;
    }

    /** Bản sao với một tham số đặt lại (null/rỗng = bỏ); đổi bộ lọc thì về trang 1 trừ khi chính là tham số {@code page}. */
    public CustomerQuery with(String key, String value) {
        Map<String, String> p = params();
        if (value == null || value.isBlank()) {
            p.remove(key);
        } else {
            p.put(key, value);
        }
        if (!"page".equals(key)) {
            p.remove("page");
        }
        return parse(p);
    }

    public CustomerQuery withPage(int page) {
        return with("page", String.valueOf(page));
    }

    public CustomerQuery withReview(boolean value) {
        return with("review", value ? "true" : null);
    }

    /** Bỏ bộ lọc và sắp xếp của các cột không hiện trong bảng (tránh lọc ngầm mà người dùng không thấy). */
    public CustomerQuery restrictedTo(Set<String> shownColumns) {
        Map<String, String> p = params();
        COLUMN_PARAMS.forEach((column, names) -> {
            if (!shownColumns.contains(column)) {
                names.forEach(p::remove);
            }
        });
        if (sort != null && !shownColumns.contains(sort.param())) {
            p.remove("sort");
            p.remove("dir");
        }
        return parse(p);
    }

    /** Số cột đang có bộ lọc (không tính phân loại, "cần kiểm tra" và ô tìm chung). */
    public int activeColumnFilters(Set<String> shownColumns) {
        int n = 0;
        Map<String, String> p = params();
        for (var e : COLUMN_PARAMS.entrySet()) {
            if (shownColumns.contains(e.getKey()) && e.getValue().stream().anyMatch(p::containsKey)) {
                n++;
            }
        }
        return n;
    }

    /** Bản sao đã bỏ mọi bộ lọc theo cột (giữ phân loại, cần kiểm tra, ô tìm chung và sắp xếp). */
    public CustomerQuery withoutColumnFilters() {
        Map<String, String> p = params();
        COLUMN_PARAMS.values().forEach(names -> names.forEach(p::remove));
        p.remove("page");
        return parse(p);
    }

    /** Bản sao đã bỏ các tham số nêu tên (đổi bộ lọc thì về trang 1). */
    public CustomerQuery without(String... keys) {
        Map<String, String> p = params();
        for (String k : keys) {
            p.remove(k);
        }
        p.remove("page");
        return parse(p);
    }

    /** Bản sao đã bỏ MỌI bộ lọc (phân loại, cần kiểm tra, ô tìm, khu vực, lọc theo cột); chỉ giữ sắp xếp. */
    public CustomerQuery withoutAnyFilter() {
        return withoutColumnFilters().without("segment", "review", "q", "area");
    }

    private static void put(Map<String, String> p, String key, String value) {
        if (value != null && !value.isBlank()) {
            p.put(key, value);
        }
    }

    private static String text(String value) {
        if (value == null) {
            return null;
        }
        String s = value.strip();
        if (s.isEmpty()) {
            return null;
        }
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) : s;
    }

    private static Integer intOf(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            int n = Integer.parseInt(value.strip());
            return n < 0 || n > 100_000 ? null : n;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate dateOf(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private static String join(Set<? extends Enum<?>> set) {
        return set.isEmpty() ? null : set.stream().map(Enum::name).collect(java.util.stream.Collectors.joining(","));
    }

    /**
     * Đọc danh sách giá trị cách nhau dấu phẩy; giá trị lạ bị bỏ, thứ tự theo khai báo để địa chỉ trang ổn định.
     * {@code allMeansNone}: chọn đủ mọi giá trị thì coi như không lọc.
     */
    private static <E extends Enum<E>> Set<E> enumSet(Class<E> type, String value, boolean allMeansNone) {
        EnumSet<E> out = EnumSet.noneOf(type);
        if (value != null) {
            for (String part : value.split(",")) {
                String t = part.strip();
                if (t.isEmpty()) {
                    continue;
                }
                try {
                    out.add(Enum.valueOf(type, t));
                } catch (IllegalArgumentException ignored) {
                    // giá trị lạ bị bỏ qua
                }
            }
        }
        if (allMeansNone && out.size() == type.getEnumConstants().length) {
            out.clear();
        }
        return java.util.Collections.unmodifiableSet(out);
    }

    private static final int MAX_AREAS = 30;

    /** Các mã khu vực hợp lệ ({@code R:}/{@code S:}/{@code P:} hoặc "U" = chưa rõ), không trùng; {@code areaAdd} là mã vừa chọn thêm. */
    private static List<String> areaList(String area, String areaAdd) {
        List<String> out = new ArrayList<>();
        for (String raw : new String[] {area, areaAdd}) {
            if (raw == null) {
                continue;
            }
            for (String part : raw.split(",")) {
                String code = validArea(part.strip());
                if (code != null && !out.contains(code) && out.size() < MAX_AREAS) {
                    out.add(code);
                }
            }
        }
        return java.util.Collections.unmodifiableList(out);
    }

    /** Chỉ nhận mã khu vực hợp lệ (hoặc "U" = chưa rõ); mã lạ bị bỏ qua. */
    private static String validArea(String area) {
        if (area == null || area.isBlank()) {
            return null;
        }
        if (GeoArea.UNKNOWN.equals(area)) {
            return area;
        }
        return GeoArea.parse(area).map(GeoArea::code).orElse(null);
    }
}
