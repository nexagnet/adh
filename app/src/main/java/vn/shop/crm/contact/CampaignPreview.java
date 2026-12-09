package vn.shop.crm.contact;

import org.springframework.stereotype.Service;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.geo.GeoArea;
import vn.shop.crm.geo.Province;
import vn.shop.crm.geo.Region;
import vn.shop.crm.geo.VnGeo;

import java.util.ArrayList;
import java.util.List;

/**
 * Xem trước một chiến dịch: đếm số khách khớp bộ lọc, chia theo khu vực, và từng điều kiện loại bớt bao nhiêu khách (đếm cộng dồn theo thứ tự).
 * CHỈ ĐẾM: không tạo lời mời, không ghi cơ sở dữ liệu, không chạm Zalo. Dùng đúng truy vấn của {@link ContactService} nên số khớp với số khách
 * mà chiến dịch thật sự sẽ lấy.
 */
@Service
public class CampaignPreview {

    /** Một dòng của bảng "từng điều kiện loại bớt": chữ, số khách còn lại sau điều kiện này, số khách điều kiện này loại. */
    public record Step(String label, long remaining, long removed) {
    }

    public record AreaCount(String label, long count) {
    }

    /** Số khách khớp ở một tỉnh (mã tỉnh khớp tệp bản đồ); mã rỗng là khách chưa rõ tỉnh. */
    public record ProvinceCount(String code, String name, long count) {
    }

    /**
     * @param matched    số khách khớp (đủ điều kiện mời, chưa từng được mời, đúng khu vực và bộ lọc)
     * @param willInvite số khách chiến dịch sẽ lấy: nhỏ hơn của {@code matched} và số khách tối đa
     * @param base       số khách đủ điều kiện mời (chưa lọc, trong khu vực đã chọn)
     * @param error      lỗi bằng chữ tiếng Việt (ví dụ chưa cài đơn đổi); khi có lỗi các số khác bằng 0
     * @param heldForReview số khách khớp bộ lọc nhưng đang bị gắn "Cần kiểm tra" nên không được mời (đơn mới nhất còn kẹt hoặc có trạng thái lạ); cho người
     *                   dùng biết trước, ví dụ khách có đơn hoàn mà rơi khỏi chiến dịch vì cờ này
     */
    public record Result(long matched, long willInvite, long base, List<Step> steps, List<AreaCount> byArea, List<ProvinceCount> byProvince,
                         String error, long heldForReview) {
        public Result(long matched, long willInvite, long base, List<Step> steps, List<AreaCount> byArea, List<ProvinceCount> byProvince, String error) {
            this(matched, willInvite, base, steps, byArea, byProvince, error, 0);
        }

        public boolean ok() {
            return error == null;
        }

        /** Số khách theo tỉnh ở dạng JSON gọn cho bản đồ nhỏ: {"ma-tinh":{"n":"Tên","c":3}}; chỉ chứa tỉnh đã biết và có khách. */
        public String provinceJson() {
            StringBuilder sb = new StringBuilder("{");
            for (ProvinceCount p : byProvince) {
                if (p.code().isEmpty() || p.count() <= 0) {
                    continue;
                }
                if (sb.length() > 1) {
                    sb.append(',');
                }
                sb.append('"').append(p.code().replaceAll("[^a-z0-9-]", "")).append("\":{\"n\":\"")
                        .append(p.name().replace("\\", "").replace("\"", "")).append("\",\"c\":").append(p.count()).append('}');
            }
            return sb.append('}').toString();
        }

        /** Số khách chưa rõ tỉnh (không vẽ được lên bản đồ). */
        public long unknownProvince() {
            return byProvince.stream().filter(p -> p.code().isEmpty()).mapToLong(ProvinceCount::count).sum();
        }

        public static Result failed(String error) {
            return new Result(0, 0, 0, List.of(), List.of(), List.of(), error, 0);
        }
    }

    private final ContactService contacts;

    public CampaignPreview(ContactService contacts) {
        this.contacts = contacts;
    }

    public Result preview(String area, int maxCount, CustomerFilter filter) {
        try {
            String scope = area == null || area.isBlank() ? null : area.strip();
            if (scope != null && !GeoArea.UNKNOWN.equals(scope) && GeoArea.parse(scope).isEmpty()) {
                throw new ImportException("Khu vực không hợp lệ.");
            }
            // Chiến dịch mời cả khách mua nhiều lần: nền là "đủ điều kiện, mọi số lần mua"; điều kiện số lần mua là bước đầu tiên của bảng.
            CustomerFilter start = filter.multi() ? CustomerFilter.anyPurchases() : CustomerFilter.NONE;
            long base = contacts.countEligibleNotInvited(scope, start);
            List<Step> steps = new ArrayList<>();
            long previous = base;
            CustomerFilter cumulative = start;
            for (CustomerFilter.Facet f : filter.facets()) {
                cumulative = CustomerFilter.and(cumulative, f.only());
                long now = contacts.countEligibleNotInvited(scope, cumulative);
                steps.add(new Step(f.label(), now, Math.max(0, previous - now)));
                previous = now;
            }
            long matched = steps.isEmpty() ? base : steps.get(steps.size() - 1).remaining();
            List<AreaCount> byArea = new ArrayList<>();
            if (scope == null) {
                for (Region r : Region.values()) {
                    byArea.add(new AreaCount(r.label(), contacts.countEligibleNotInvited(GeoArea.region(r).code(), filter)));
                }
                byArea.add(new AreaCount("Chưa rõ khu vực", contacts.countEligibleNotInvited(GeoArea.UNKNOWN, filter)));
            }
            List<ProvinceCount> byProvince = new ArrayList<>();
            contacts.countEligibleNotInvitedByProvince(scope, filter).forEach((code, n) -> {
                String name = code.isEmpty() ? "Chưa rõ tỉnh" : VnGeo.byCode(code).map(Province::name).orElse(code);
                byProvince.add(new ProvinceCount(code, name, n));
            });
            byProvince.sort(java.util.Comparator.comparingLong(ProvinceCount::count).reversed().thenComparing(ProvinceCount::name));
            return new Result(matched, Math.min(matched, Math.max(0, maxCount)), base, List.copyOf(steps), List.copyOf(byArea),
                    List.copyOf(byProvince), null, contacts.countHeldForReview(scope, filter));
        } catch (ImportException e) {
            return Result.failed(e.getMessage());
        }
    }
}
