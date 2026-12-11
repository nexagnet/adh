package vn.shop.crm.customers;

import vn.shop.crm.shipping.Carrier;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * "Hồ sơ kiểm tra": vì sao khách bị gắn "Cần kiểm tra" và đã có bằng chứng gì trong Adh (11/12/2026, bằng quy tắc, không dùng AI).
 *
 * <p>Cờ chỉ có hai lý do ({@link CustomerClassifier.ReviewReason}), cả hai đều nằm ở đơn MỚI NHẤT của khách. Điều chưa biết
 * là đơn đó thật sự ra sao, nên hồ sơ gom các bằng chứng CÓ SẴN (file đối soát J&amp;T, bảng dịch trạng thái, lịch sử đổi trạng thái,
 * tuổi của đơn, dấu hiệu đơn đổi) thành một nguyên nhân chi tiết kèm việc nên làm. Chỉ ĐỌC và giải thích: không bao giờ đổi
 * trạng thái đơn, bỏ cờ hay mời khách.
 */
public record ReviewDiagnosis(Cause cause, long shipmentId, Carrier carrier, String headline, List<String> evidence,
                              boolean exchangeHint) {

    /** Nguyên nhân chi tiết; mỗi nguyên nhân có một việc nên làm (và đường dẫn nếu làm được ngay trong Adh). */
    public enum Cause {
        UNMAPPED_STATUS("Trạng thái của hãng chưa được dịch",
                "Dịch trạng thái này ở mục Trạng thái đơn; xong là khách tự hết cờ.", "/status-mappings"),
        MAPPED_UNKNOWN("Trạng thái đã được đặt là \"chưa xác định\"",
                "Xem lại nghĩa của trạng thái này ở mục Trạng thái đơn.", "/status-mappings"),
        SETTLEMENT_PROVEN_NOT_APPLIED("Đối soát J&T cho thấy đã giao nhưng đơn chưa được cập nhật",
                "Nhập lại file đối soát chứa đơn này; nếu vẫn còn cờ thì báo người phát triển (đây là chỗ lệch dữ liệu).",
                "/imports/settlement"),
        SETTLEMENT_RETURN("Đối soát J&T có phí hoàn, nhiều khả năng đơn đã hoàn",
                "Tra đơn trên J&T; nếu đã hoàn thì nhập file đơn mới hơn để trạng thái được cập nhật.", null),
        SETTLEMENT_UNPROVEN("Có trong đối soát J&T nhưng chưa đủ bằng chứng đã giao",
                "Tra đơn trên J&T để biết đã giao hay chưa.", null),
        SETTLEMENT_MISSING("Đối soát J&T đã phủ tới ngày đơn nhưng không có đơn này",
                "Tra đơn trên J&T: nhiều khả năng chưa giao, chưa thu COD hoặc đã thất lạc.", null),
        SETTLEMENT_NOT_REACHED("Đơn mới hơn các file đối soát J&T đã nhập",
                "Nhập file đối soát J&T mới hơn; đơn đã giao sẽ tự được nâng lên giao thành công.", "/imports/settlement"),
        NO_SETTLEMENT_FILE("Chưa nhập file đối soát J&T nào",
                "Nhập file đối soát J&T; đơn đã giao sẽ tự được nâng lên giao thành công.", "/imports/settlement"),
        NO_SETTLEMENT_SOURCE("Hãng không có file đối soát để đối chiếu",
                "Tra đơn trực tiếp trên hãng vận chuyển.", null);

        private final String label;
        private final String action;
        private final String href;

        Cause(String label, String action, String href) {
            this.label = label;
            this.action = action;
            this.href = href;
        }

        public String label() {
            return label;
        }

        /** Việc nên làm, một câu. */
        public String action() {
            return action;
        }

        /** Trang trong Adh để làm việc đó; null nếu phải tra bên ngoài. */
        public String href() {
            return href;
        }
    }

    /** Trạng thái gốc của hãng trong bảng dịch. */
    public enum MapState {
        UNMAPPED, MAPPED_UNKNOWN, MAPPED_OTHER
    }

    /**
     * Bằng chứng về đơn mới nhất. Mọi giá trị lấy từ dữ liệu Adh đã có.
     *
     * @param statusChanges        số lần hãng đổi trạng thái đơn này trong lịch sử (0 nếu không có lịch sử)
     * @param settlementLines      số dòng đối soát J&amp;T của đúng mã vận đơn này
     * @param latestSettlementTo   ngày cuối cùng mà các file đối soát J&amp;T đã nhập phủ tới (null nếu chưa nhập file nào)
     * @param exchangeWord         từ khóa đơn đổi khớp với đơn này (null nếu không khớp hoặc chủ shop chưa khai)
     */
    public record Evidence(long shipmentId, Carrier carrier, boolean unknownStatus, String rawStatus, MapState mapState,
                           long sameStatusShipments, int ageDays, LocalDate createdOn, int statusChanges, int earlierSuccessful,
                           int settlementLines, boolean settlementReturnFee, boolean settlementSigned, boolean settlementProven,
                           LocalDate latestSettlementTo, String exchangeWord) {
    }

    /** Quy tắc thuần: từ bằng chứng suy ra nguyên nhân. Không đụng cơ sở dữ liệu. */
    public static ReviewDiagnosis decide(Evidence e) {
        Cause cause;
        if (e.carrier() == Carrier.JT_EXPRESS && e.settlementProven()) {
            cause = Cause.SETTLEMENT_PROVEN_NOT_APPLIED;
        } else if (e.unknownStatus()) {
            cause = e.mapState() == MapState.MAPPED_UNKNOWN ? Cause.MAPPED_UNKNOWN : Cause.UNMAPPED_STATUS;
        } else if (e.carrier() != Carrier.JT_EXPRESS) {
            cause = Cause.NO_SETTLEMENT_SOURCE;
        } else if (e.settlementLines() > 0) {
            cause = e.settlementReturnFee() ? Cause.SETTLEMENT_RETURN : Cause.SETTLEMENT_UNPROVEN;
        } else if (e.latestSettlementTo() == null) {
            cause = Cause.NO_SETTLEMENT_FILE;
        } else if (e.createdOn() != null && e.createdOn().isAfter(e.latestSettlementTo())) {
            cause = Cause.SETTLEMENT_NOT_REACHED;
        } else {
            cause = Cause.SETTLEMENT_MISSING;
        }
        return new ReviewDiagnosis(cause, e.shipmentId(), e.carrier(), cause.label(), evidenceLines(e, cause),
                e.exchangeWord() != null);
    }

    private static List<String> evidenceLines(Evidence e, Cause cause) {
        List<String> lines = new ArrayList<>();
        String carrier = e.carrier().label();
        lines.add("Đơn mới nhất của khách (" + carrier + ") đang ở trạng thái \"" + e.rawStatus() + "\", tạo cách đây "
                + e.ageDays() + " ngày.");
        if (e.unknownStatus() && e.sameStatusShipments() > 1) {
            lines.add("Có " + (e.sameStatusShipments() - 1) + " đơn khác của " + carrier + " cũng mang trạng thái này; dịch một lần là gỡ cờ cho cả nhóm.");
        }
        if (e.statusChanges() <= 1 && !e.unknownStatus()) {
            lines.add("Hãng chưa từng báo trạng thái nào khác cho đơn này kể từ lần nhập đầu tiên.");
        } else if (e.statusChanges() > 1) {
            lines.add("Hãng đã đổi trạng thái đơn này " + (e.statusChanges() - 1) + " lần; lần gần nhất dừng ở \"" + e.rawStatus() + "\".");
        }
        if (e.carrier() == Carrier.JT_EXPRESS) {
            if (e.settlementLines() > 0) {
                lines.add("Có " + e.settlementLines() + " dòng đối soát J&T cho mã vận đơn này"
                        + (e.settlementSigned() ? ", có ngày ký nhận" : ", chưa có ngày ký nhận")
                        + (e.settlementReturnFee() ? ", có phí hoàn." : ", không có phí hoàn."));
            } else if (e.latestSettlementTo() == null) {
                lines.add("Chưa nhập file đối soát J&T nào nên chưa có gì để đối chiếu.");
            } else {
                lines.add("Các file đối soát J&T đã nhập phủ tới ngày " + e.latestSettlementTo().format(DATE)
                        + "; không có dòng nào của đơn này.");
            }
        } else {
            lines.add("Viettel Post không có file đối soát nên Adh không có cách đối chiếu ngoài trạng thái hãng báo.");
        }
        if (e.earlierSuccessful() > 0) {
            lines.add("Khách đã có " + e.earlierSuccessful() + " lần mua thành công trước đó; đơn này chỉ là đơn mới nhất, chưa rõ kết quả.");
        }
        if (e.exchangeWord() != null) {
            lines.add("Có dấu hiệu đơn đổi (khớp từ khóa \"" + e.exchangeWord() + "\" chủ shop đã khai); đơn đổi thường không đi theo luồng giao hàng thường.");
        }
        if (cause == Cause.SETTLEMENT_MISSING && e.ageDays() >= 90) {
            lines.add("Đơn đã quá 90 ngày: rất khó còn đang giao, nên tra sớm.");
        }
        return List.copyOf(lines);
    }

    private static final java.time.format.DateTimeFormatter DATE = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public String action() {
        return cause.action();
    }

    public String href() {
        return cause.href();
    }
}
