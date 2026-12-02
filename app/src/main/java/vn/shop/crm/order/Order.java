package vn.shop.crm.order;

import vn.shop.crm.common.PhoneNormalizer;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Một đơn bán và các dòng hàng. {@code provinceName}, {@code wardName} lấy từ danh mục hành chính theo mã. */
public record Order(long id, String jtRef, String source, OrderStatus status, boolean autoCreated, Long customerId, Long accountId,
                    String receiverName, String receiverPhone, String provinceCode, String provinceName, String wardCode, String wardName,
                    String addressLine, boolean inGroup, int goodsValue, int codAmount, int weightGram, String note, String evidence,
                    String reviewReason, String billCode, Integer jtFee, String jtEnv, String jtError, OffsetDateTime wrongAt,
                    OffsetDateTime createdAt, String createdBy, List<Line> lines) {

    public record Line(Long productId, String name, int quantity, int unitPrice, int weightGram) {
        public int amount() {
            return quantity * unitPrice;
        }
    }

    public String phoneText() {
        return receiverPhone.isEmpty() ? "" : PhoneNormalizer.toDisplay(receiverPhone);
    }

    public String codText() {
        return Money.format(codAmount);
    }

    public int itemCount() {
        return lines.stream().mapToInt(Line::quantity).sum();
    }

    public String itemsText() {
        return lines.stream().map(l -> l.quantity() + " × " + l.name()).collect(Collectors.joining(", "));
    }

    public String fullAddress() {
        return Stream.of(addressLine, wardName, provinceName).filter(s -> s != null && !s.isBlank()).collect(Collectors.joining(", "));
    }
}
