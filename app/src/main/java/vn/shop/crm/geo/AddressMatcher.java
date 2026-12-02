package vn.shop.crm.geo;

import vn.shop.crm.geo.AdminUnits.WardEntry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * So khớp địa chỉ viết tay ("12 Lê Lợi, phường Bến Thành, TP HCM") với danh mục hành chính hai cấp. Nguyên tắc: <b>chỉ coi là khớp khi chỉ có một đáp án</b>;
 * mơ hồ hay không thấy thì trả đúng như vậy để người chọn, không bao giờ đoán bừa (đơn gửi sai xã là đơn thật gửi sai chỗ).
 *
 * <p>Tỉnh: dùng {@link VnGeo#detect} (đã xử lý "đường Hồ Chí Minh", "phường Hòa Bình" không phải tỉnh) rồi đổi sang tỉnh mới bằng {@link LegacyProvinces}.
 * Xã/phường: chỉ tìm trong tỉnh đó. Tên có từ "phường/xã/đặc khu" (hoặc "p.", "x.") đứng ngay trước được ưu tiên; tên không có từ loại chỉ được nhận khi
 * khớp duy nhất và đủ dài (tên một số hay chữ ngắn như "Phường 1" bắt buộc có từ loại, tránh nhầm số nhà).
 *
 * <p>Thuần hàm, không đọc cơ sở dữ liệu, không ghi gì, không gọi ra ngoài.
 */
public final class AddressMatcher {

    private static final int MAX_LENGTH = 1000;
    private static final int MAX_CANDIDATES = 8;
    private static final Set<String> PHUONG_WORDS = Set.of("phuong", "p");
    private static final Set<String> XA_WORDS = Set.of("xa", "x");

    private final AdminUnits units;

    public AddressMatcher(AdminUnits units) {
        this.units = units;
    }

    public static AddressMatcher standard() {
        return new AddressMatcher(AdminUnits.standard());
    }

    private enum Prefix {
        /** Từ loại đứng trước đúng loại của đơn vị. */
        SAME_KIND(3),
        /** Không có từ loại. */
        NONE(2),
        /** Từ loại khác loại (viết "xã" cho nơi nay là phường). */
        OTHER_KIND(1);

        final int score;

        Prefix(int score) {
            this.score = score;
        }
    }

    private record Hit(WardEntry entry, int start, int end, Prefix prefix) {
    }

    public AddressMatch match(String address) {
        if (address == null || address.isBlank() || address.length() > MAX_LENGTH) {
            return new AddressMatch(AddressMatch.Status.PROVINCE_NOT_FOUND, null, null, List.of(), false);
        }
        Optional<Province> legacy = VnGeo.detect(address);
        Optional<AdminProvince> province = legacy.flatMap(p -> LegacyProvinces.newCode(p.code())).flatMap(units::province);
        if (province.isEmpty()) {
            return new AddressMatch(AddressMatch.Status.PROVINCE_NOT_FOUND, null, null, List.of(), false);
        }
        AdminProvince prov = province.get();
        boolean legacyName = LegacyProvinces.changed(legacy.get(), prov);

        // tên tỉnh (cũ và mới) đứng trong địa chỉ không được tính là tên một phường trùng tên ("Phường Bình Dương" trong TP. Hồ Chí Minh)
        Set<String> provinceNames = new HashSet<>(List.of(AddressText.plain(legacy.get().name()), AddressText.plain(prov.name())));
        List<Hit> hits = findHits(AddressText.tokens(address), units.entriesOf(prov.code()), provinceNames);
        if (hits.isEmpty()) {
            return new AddressMatch(AddressMatch.Status.PROVINCE_ONLY, prov, null, List.of(), legacyName);
        }
        List<AdminWard> wards = distinctWards(hits);
        if (wards.size() == 1) {
            return new AddressMatch(AddressMatch.Status.MATCHED, prov, wards.get(0), List.of(), legacyName);
        }
        return new AddressMatch(AddressMatch.Status.WARD_AMBIGUOUS, prov, null,
                wards.size() > MAX_CANDIDATES ? wards.subList(0, MAX_CANDIDATES) : wards, legacyName);
    }

    private static List<Hit> findHits(String[] address, Collection<WardEntry> entries, Set<String> provinceNames) {
        List<Hit> all = new ArrayList<>();
        for (WardEntry e : entries) {
            String[] name = e.tokens();
            if (name.length == 0 || name.length > address.length) {
                continue;
            }
            for (int s = 0; s + name.length <= address.length; s++) {
                if (!sameAt(address, s, name)) {
                    continue;
                }
                Prefix prefix = prefixBefore(address, s, e.ward().kind());
                if (prefix == Prefix.NONE && (e.needsPrefix() || provinceNames.contains(String.join(" ", name)))) {
                    continue;
                }
                all.add(new Hit(e, s, s + name.length, prefix));
            }
        }
        if (all.isEmpty()) {
            return all;
        }
        // chỉ giữ mức chắc nhất: có từ loại đúng > không có từ loại > từ loại sai loại
        int best = all.stream().mapToInt(h -> h.prefix().score).max().orElse(0);
        List<Hit> top = all.stream().filter(h -> h.prefix().score == best).toList();
        // tên nằm gọn trong một tên dài hơn cũng khớp ("Tân" trong "Tân Phú") thì bỏ tên ngắn
        List<Hit> result = new ArrayList<>();
        for (Hit h : top) {
            boolean swallowed = top.stream().anyMatch(o -> o != h && o.start() <= h.start() && o.end() >= h.end()
                    && (o.end() - o.start()) > (h.end() - h.start()));
            if (!swallowed) {
                result.add(h);
            }
        }
        return result;
    }

    private static List<AdminWard> distinctWards(List<Hit> hits) {
        Map<String, AdminWard> byCode = new LinkedHashMap<>();
        for (Hit h : hits) {
            byCode.putIfAbsent(h.entry().ward().code(), h.entry().ward());
        }
        return new ArrayList<>(byCode.values());
    }

    private static boolean sameAt(String[] address, int from, String[] name) {
        for (int i = 0; i < name.length; i++) {
            if (!address[from + i].equals(name[i])) {
                return false;
            }
        }
        return true;
    }

    private static Prefix prefixBefore(String[] address, int start, AdminWard.Kind kind) {
        if (start == 0) {
            return Prefix.NONE;
        }
        String prev = address[start - 1];
        boolean dacKhu = prev.equals("khu") && start >= 2 && address[start - 2].equals("dac");
        boolean phuong = PHUONG_WORDS.contains(prev);
        boolean xa = XA_WORDS.contains(prev);
        if (!dacKhu && !phuong && !xa) {
            return Prefix.NONE;
        }
        boolean same = switch (kind) {
            case PHUONG -> phuong;
            case XA -> xa;
            case DAC_KHU -> dacKhu;
        };
        return same ? Prefix.SAME_KIND : Prefix.OTHER_KIND;
    }
}
