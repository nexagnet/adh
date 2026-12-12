package vn.shop.crm.customers;

import vn.shop.crm.geo.GeoArea;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Các thẻ "đang lọc" hiện trên khối lọc của bảng khách: mỗi thẻ nói rõ MỘT điều kiện (cột nhiều giá trị thì mỗi giá trị
 * một thẻ) và có đường dẫn để bỏ riêng điều kiện đó. Cách sắp xếp cũng là một thẻ để bỏ được.
 */
public final class CustomerFilterChips {

    public record Chip(String label, String removeUrl) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private CustomerFilterChips() {
    }

    public static List<Chip> of(CustomerQuery q, CustomerListLinks links) {
        List<Chip> chips = new ArrayList<>();
        multi(chips, links, "segment", "Loại", q.segments(), Segment::label);
        if (q.review()) {
            chips.add(new Chip("Chỉ khách cần kiểm tra", links.without("review")));
        }
        for (String area : q.areas()) {
            String label = GeoArea.UNKNOWN.equals(area) ? "Chưa rõ khu vực"
                    : GeoArea.parse(area).map(GeoArea::label).orElse(area);
            chips.add(new Chip("Khu vực: " + label, links.withoutValue("area", area)));
        }
        if (q.q() != null) {
            chips.add(new Chip("Tìm: " + q.q(), links.without("q")));
        }
        if (q.phone() != null) {
            chips.add(new Chip("Số điện thoại: " + q.phone(), links.without("phone")));
        }
        if (q.name() != null) {
            chips.add(new Chip("Khách: " + q.name(), links.without("name")));
        }
        if (q.address() != null) {
            chips.add(new Chip("Địa chỉ: " + q.address(), links.without("address")));
        }
        if (q.buyFrom() != null || q.buyTo() != null) {
            chips.add(new Chip("Lần mua: " + range(q.buyFrom(), q.buyTo()), links.without("buyFrom", "buyTo")));
        }
        if (q.lastFrom() != null || q.lastTo() != null) {
            chips.add(new Chip("Mua gần nhất: " + range(q.lastFrom() == null ? null : q.lastFrom().format(DAY),
                    q.lastTo() == null ? null : q.lastTo().format(DAY)), links.without("lastFrom", "lastTo")));
        }
        multi(chips, links, "approval", "Duyệt mời", q.approvals(), CustomerQuery.Approval::label);
        multi(chips, links, "invite", "Lời mời", q.invites(), CustomerQuery.Invite::label);
        multi(chips, links, "note", "Ghi chú", q.notes(), CustomerQuery.NoteFilter::label);
        multi(chips, links, "source", "Khách từ", q.sources(), CustomerQuery.Source::label);
        multi(chips, links, "messaged", "Đã nhắn", q.messageds(), CustomerQuery.Messaged::label);
        if (q.sort() != null) {
            chips.add(new Chip("Sắp xếp: " + CustomerColumn.labelOf(q.sort().param())
                    + (q.desc() ? " (giảm dần)" : " (tăng dần)"), links.withoutSort()));
        }
        return chips;
    }

    private static <E extends Enum<E>> void multi(List<Chip> chips, CustomerListLinks links, String param, String title,
                                                  java.util.Set<E> values, Function<E, String> label) {
        for (E v : values) {
            chips.add(new Chip(title + ": " + label.apply(v), links.withoutValue(param, v.name())));
        }
    }

    private static String range(Object from, Object to) {
        if (from != null && to != null) {
            return from.equals(to) ? from.toString() : "từ " + from + " đến " + to;
        }
        return from != null ? "từ " + from : "đến " + to;
    }
}
