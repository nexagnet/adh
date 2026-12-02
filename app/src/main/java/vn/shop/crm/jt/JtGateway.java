package vn.shop.crm.jt;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cửa DUY NHẤT gọi J&T. Tạo đơn là việc không đảo ngược được (shipper đến lấy hàng thật ở môi trường chính thức) nên chỉ có một chỗ gọi
 * đường dẫn tạo đơn (khóa bằng test). Không tự thử lại.
 */
public class JtGateway {

    /** Mã lỗi J&T: trùng {@code txlogisticId}, tức đơn này đã được J&T nhận trước đó. */
    public static final String DUPLICATE_CODE = "145003204";
    private static final String ADDRESS_NATIONAL = "1";

    private final JtClient client;
    private final JtProperties props;

    JtGateway(JtClient client, JtProperties props) {
        this.client = client;
        this.props = props;
    }

    public boolean enabled() {
        return props.enabled();
    }

    public boolean live() {
        return props.live();
    }

    /** "THAT" hoặc "THU": ghi vào đơn để không đem đơn của môi trường này sang gọi môi trường kia. */
    public String env() {
        return props.live() ? "THAT" : "THU";
    }

    public JtResult createOrder(JtParcel p) {
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("txlogisticId", p.ref());
        biz.put("orderType", "1");
        biz.put("serviceType", "1");
        biz.put("deliveryType", "1");
        biz.put("selfAddress", ADDRESS_NATIONAL);
        biz.put("payType", props.payType());
        biz.put("productType", "EXPRESS");
        biz.put("goodsType", "bm000010");
        biz.put("isInsured", 0);
        biz.put("goodsValue", p.goodsValue());
        biz.put("codMoney", String.valueOf(p.codAmount()));
        biz.put("remark", clip(p.remark(), 200));
        biz.put("sender", party(p.sender()));
        biz.put("receiver", party(p.receiver()));
        biz.put("packageInfo", Map.of("weight", kilos(p.weightGram())));
        biz.put("totalQuantity", p.items().stream().mapToInt(JtParcel.Item::quantity).sum());
        List<Map<String, Object>> items = new ArrayList<>();
        for (JtParcel.Item i : p.items()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("itemName", clip(i.name(), 500));
            m.put("englishName", clip(ascii(i.name()), 100));
            m.put("number", String.valueOf(i.quantity()));
            m.put("itemValue", String.valueOf(i.unitPrice()));
            items.add(m);
        }
        biz.put("items", items);
        return client.post("/order/addOrder", biz);
    }

    public JtResult cancelOrder(String ref, String reason) {
        return client.post("/order/cancelOrder", Map.of("txlogisticId", ref, "reason", clip(reason, 100)));
    }

    /** Phiếu gửi (PDF base64) của đơn đã tạo. Dùng được cả để kiểm xem J&T đã nhận đơn chưa. */
    public JtResult printOrder(String ref) {
        return client.post("/order/printOrder", Map.of("txlogisticId", ref, "templateSize", props.labelSize()));
    }

    public JtResult quote(JtParcel p) {
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("weight", kilos(p.weightGram()));
        biz.put("selfAddress", ADDRESS_NATIONAL);
        biz.put("isInsured", 0);
        biz.put("goodsValue", p.goodsValue());
        biz.put("codMoney", String.valueOf(p.codAmount()));
        biz.put("goodsType", "bm000010");
        biz.put("productType", "EXPRESS");
        biz.put("sender", Map.of("prov", p.sender().province(), "area", p.sender().ward()));
        biz.put("receiver", Map.of("prov", p.receiver().province(), "area", p.receiver().ward()));
        return client.post("/spmComCost/getComCost", biz);
    }

    public JtResult trace(String billCode) {
        return client.post("/logistics/trace", Map.of("billCodes", billCode));
    }

    private static Map<String, Object> party(JtParcel.Party p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", clip(p.name(), 40));
        m.put("mobile", p.phone());
        m.put("prov", p.province());
        m.put("area", p.ward());
        m.put("address", clip(p.address(), 250));
        return m;
    }

    /** Cân nặng kg hai chữ số lẻ, tối thiểu 0.01. */
    static String kilos(int grams) {
        return String.format(java.util.Locale.ROOT, "%.2f", Math.max(10, grams) / 1000.0);
    }

    static String ascii(String s) {
        String n = Normalizer.normalize(s.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.replaceAll("[^\\x20-\\x7E]", " ").strip();
    }

    private static String clip(String s, int max) {
        String t = s == null ? "" : s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }
}
