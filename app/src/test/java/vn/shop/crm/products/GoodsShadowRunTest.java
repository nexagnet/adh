package vn.shop.crm.products;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.customers.CustomerService;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rà soát 15/12/2026, việc 8 (chủ dự án duyệt 16/12): Jev đọc từng tên hàng (nhóm hàng và loại đơn), chạy XEM TRƯỚC, mẹ chỉ duyệt các tên AI và
 * từ khóa lệch nhau, rồi bật dùng thật. Đơn đổi do AI nhận ra chỉ có tác dụng khi có người duyệt (AI chỉ được siết).
 */
class GoodsShadowRunTest extends AbstractPostgresTest {

    private static final String PHONE = "+84900000081";
    private static final String SHIRT = "Áo điều hòa xanh size L";
    private static final String WARRANTY = "bảo hành quạt";

    @Autowired
    ProductGroupService groups;
    @Autowired
    CustomerService customers;

    private long batch;
    private int seq;

    private void ship(String goods) {
        if (batch == 0) {
            batch = jdbc.sql("INSERT INTO import_batch (carrier, filename, sha256, file_content) VALUES ('JT_EXPRESS', 'f.csv', 'x', '\\x00') RETURNING id")
                    .query(Long.class).single();
        }
        seq++;
        jdbc.sql("""
                INSERT INTO shipment (carrier, tracking_no, receiver_phone_raw, receiver_phone, created_on, raw_status, status_key,
                                      canonical_status, goods, raw_payload, first_batch_id, last_batch_id)
                VALUES ('JT_EXPRESS', :t, :p, :p, now() - make_interval(days => :d), 'x', 'x', 'DELIVERED', :g, '{}'::jsonb, :b, :b)""")
                .param("t", "JTS" + seq).param("p", PHONE).param("d", 30 - seq).param("g", goods).param("b", batch).update();
    }

    private String segment() {
        return jdbc.sql("SELECT segment || ':' || successful_purchases FROM customer WHERE phone = :p").param("p", PHONE)
                .query(String.class).single();
    }

    /** Nhà cung cấp giả: trả lời theo tên hàng như Jev (có câu hỏi đơn đổi). */
    private static ProductClassifierBackend fake(Map<String, ProductAiClassifier.Suggestion> byName) {
        return new ProductClassifierBackend() {
            @Override
            public String name() {
                return "jev";
            }

            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public Optional<List<ProductAiClassifier.Suggestion>> classify(List<ProductAiClassifier.Item> items) {
                List<ProductAiClassifier.Suggestion> out = new ArrayList<>();
                for (ProductAiClassifier.Item it : items) {
                    var s = byName.get(it.name());
                    if (s != null) {
                        out.add(new ProductAiClassifier.Suggestion(it.id(), s.groups(), s.confidence(), s.exchange()));
                    }
                }
                return Optional.of(out);
            }
        };
    }

    private long newRun(boolean shadow) {
        return jdbc.sql("INSERT INTO goods_ai_run (provider, status, min_confidence, created_by, shadow) VALUES ('jev', 'RUNNING', 0.85, 't', :s) RETURNING id")
                .param("s", shadow).query(Long.class).single();
    }

    @Test
    void chayXemTruocChuaCoTacDungMeDuyetChoLechRoiBatDungThat() {
        ship(SHIRT);
        ship(WARRANTY);
        customers.recalculate(List.of(PHONE));
        assertThat(segment()).isEqualTo("REPEAT:2"); // từ khóa không biết "bảo hành quạt" là đơn đổi

        var backend = fake(Map.of(
                SHIRT, new ProductAiClassifier.Suggestion(0, EnumSet.of(ProductGroup.AO_DIEU_HOA), 0.95, false),
                WARRANTY, new ProductAiClassifier.Suggestion(0, EnumSet.of(ProductGroup.PHU_KIEN_KHAC), 0.92, true)));
        long run = newRun(true);
        groups.runGoods(run, backend, true);

        // xem trước: chưa áp dụng gì, khách giữ nguyên
        assertThat(jdbc.sql("SELECT count(*) FROM goods_ai_rule WHERE applied").query(Long.class).single()).isZero();
        assertThat(segment()).isEqualTo("REPEAT:2");
        // chỉ tên lệch từ khóa phải duyệt; tên khớp không làm rối danh sách
        var review = groups.lowConfidence(10);
        assertThat(review).extracting(ProductGroupService.LowConfidence::goods).containsExactly(WARRANTY);
        assertThat(review.getFirst().disagrees()).isTrue();
        assertThat(review.getFirst().exchange()).isTrue();
        assertThat(review.getFirst().keywordExchange()).isFalse();
        assertThat(review.getFirst().keywordGroups()).isEqualTo(Set.of(ProductGroup.PHU_KIEN_KHAC));
        assertThat(groups.goodsRuns().getFirst().activatable()).isTrue();

        // bật dùng thật: chỉ tên khớp có tác dụng, đơn đổi do AI nhận ra vẫn chờ người duyệt
        assertThat(groups.activateGoodsRun(run)).isEqualTo(1);
        assertThat(groups.goodsRuns().getFirst().activatable()).isFalse();
        assertThat(segment()).isEqualTo("REPEAT:2");

        // mẹ duyệt: "bảo hành quạt" là đơn đổi, không còn tính là lần mua thứ hai
        assertThat(groups.approveGoods(WARRANTY)).isTrue();
        assertThat(segment()).isEqualTo("ONE_TIME:1");

        // hoàn tác: quay về từ khóa
        groups.undoGoodsRun(run);
        assertThat(segment()).isEqualTo("REPEAT:2");
    }

    @Test
    void chayThatVanKhongTuApDungDonDoiDoAiNhanRa() {
        ship(SHIRT);
        ship(WARRANTY);
        ship("Đổi pin");
        customers.recalculate(List.of(PHONE));
        assertThat(segment()).isEqualTo("REPEAT:2");

        var backend = fake(Map.of(
                WARRANTY, new ProductAiClassifier.Suggestion(0, EnumSet.of(ProductGroup.PHU_KIEN_KHAC), 0.99, true),
                "Đổi pin", new ProductAiClassifier.Suggestion(0, EnumSet.of(ProductGroup.PIN), 0.99, true)));
        long run = newRun(false);
        groups.runGoods(run, backend, false);

        // "Đổi pin": AI và từ khóa cùng thấy đơn đổi nên áp dụng ngay; "bảo hành quạt": chỉ AI thấy, phải chờ duyệt
        assertThat(jdbc.sql("SELECT goods FROM goods_ai_rule WHERE applied").query(String.class).list()).containsExactly("Đổi pin");
        assertThat(groups.lowConfidence(10)).extracting(ProductGroupService.LowConfidence::goods).containsExactly(WARRANTY);
        assertThat(segment()).isEqualTo("REPEAT:2");
    }
}
