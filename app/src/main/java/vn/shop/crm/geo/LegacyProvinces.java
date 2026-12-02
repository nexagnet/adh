package vn.shop.crm.geo;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Tỉnh cũ (63 tỉnh, mã của {@link VnGeo}) thuộc tỉnh mới nào sau sắp xếp 01/07/2025 (còn 34 tỉnh). Khách và vận đơn cũ vẫn ghi tên tỉnh cũ
 * ("Bình Dương", "Kon Tum"), nên bước so khớp địa chỉ đổi tên đó sang tỉnh mới trước khi tìm xã phường.
 *
 * <p>Bảng này theo Nghị quyết 202/2025/QH15 và chỉ nói tỉnh cũ nằm trong tỉnh mới nào, KHÔNG nói xã cũ thành xã mới nào.
 * Địa chỉ ghi xã cũ mà tên không còn trong danh mục thì kết quả chỉ tới mức tỉnh.
 */
public final class LegacyProvinces {

    // mã tỉnh cũ (VnGeo) | mã tỉnh mới
    private static final String TABLE = """
            lai-chau|12
            dien-bien|11
            son-la|14
            hoa-binh|25
            ha-giang|08
            cao-bang|04
            bac-kan|19
            lang-son|20
            tuyen-quang|08
            thai-nguyen|19
            phu-tho|25
            bac-giang|24
            quang-ninh|22
            lao-cai|15
            yen-bai|15
            ha-noi|01
            hai-phong|31
            vinh-phuc|25
            bac-ninh|24
            hai-duong|31
            hung-yen|33
            thai-binh|33
            ha-nam|37
            nam-dinh|37
            ninh-binh|37
            thanh-hoa|38
            nghe-an|40
            ha-tinh|42
            quang-binh|44
            quang-tri|44
            hue|46
            da-nang|48
            quang-nam|48
            quang-ngai|51
            binh-dinh|52
            phu-yen|66
            khanh-hoa|56
            ninh-thuan|56
            binh-thuan|68
            kon-tum|51
            gia-lai|52
            dak-lak|66
            dak-nong|68
            lam-dong|68
            binh-phuoc|75
            tay-ninh|80
            binh-duong|79
            dong-nai|75
            ba-ria-vung-tau|79
            tphcm|79
            long-an|80
            tien-giang|82
            ben-tre|86
            tra-vinh|86
            vinh-long|86
            dong-thap|82
            an-giang|91
            kien-giang|91
            can-tho|92
            hau-giang|92
            soc-trang|92
            bac-lieu|96
            ca-mau|96
            """;

    private static final Map<String, String> NEW_CODE = new HashMap<>();

    static {
        for (String line : TABLE.strip().split("\n")) {
            String[] f = line.strip().split("\\|");
            NEW_CODE.put(f[0], f[1]);
        }
    }

    private LegacyProvinces() {
    }

    /** Mã tỉnh mới của một tỉnh cũ (mã {@link VnGeo}). Rỗng nếu mã lạ. */
    public static Optional<String> newCode(String legacyCode) {
        return Optional.ofNullable(legacyCode == null ? null : NEW_CODE.get(legacyCode));
    }

    /** Số tỉnh cũ có trong bảng, để test khóa đủ 63. */
    static int size() {
        return NEW_CODE.size();
    }

    /** Tỉnh cũ này đã bị gộp hoặc đổi tên (tên tỉnh mới khác tên tỉnh cũ). */
    public static boolean changed(Province legacy, AdminProvince current) {
        return !AddressText.plain(legacy.name()).equals(AddressText.plain(current.name()));
    }
}
