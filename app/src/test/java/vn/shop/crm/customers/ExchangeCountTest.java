package vn.shop.crm.customers;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ExchangeMarkers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Rà soát N4 (chủ dự án duyệt 16/12/2026): đơn đổi, gửi bù, trả hàng không làm khách mua 1 lần thành "mua từ 2 lần". */
class ExchangeCountTest extends AbstractPostgresTest {

    private static final String PHONE = "+84900000071";

    @Autowired
    CustomerService customers;
    @Autowired
    ExchangeMarkers markers;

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
                .param("t", "JTX" + seq).param("p", PHONE).param("d", 30 - seq).param("g", goods).param("b", batch).update();
    }

    private String segment() {
        return jdbc.sql("SELECT segment || ':' || successful_purchases FROM customer WHERE phone = :p").param("p", PHONE)
                .query(String.class).single();
    }

    @Test
    void khachDuocDoiHangVanLaMuaMotLan() {
        ship("Áo điều hòa xanh size L");
        ship("đổi 1 c quạt 3 c");
        ship("gửi bù 1 dây vuông");
        customers.recalculate(List.of(PHONE));
        assertThat(segment()).isEqualTo("ONE_TIME:1");
    }

    @Test
    void doiCachNhanBietDonDoiThiTinhLaiKhachNgay() {
        ship("Áo điều hòa xanh size L");
        ship("Bảo hành quạt");
        customers.recalculate(List.of(PHONE));
        assertThat(segment()).isEqualTo("REPEAT:2");
        markers.save("", "bảo hành", "", "admin");
        assertThat(segment()).isEqualTo("ONE_TIME:1");
    }
}
