package vn.shop.crm.inbox;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ContactService;

import static org.assertj.core.api.Assertions.assertThat;

/** Đoán ý định mua lại: lấy nhãn tin gần nhất của từng khách, xếp ưu tiên, bỏ khách từ chối, chỉ đọc. */
class BuyIntentTest extends AbstractPostgresTest {

    @Autowired BuyIntent intent;
    @Autowired ContactService contacts;

    private long customer(String phone, String name) {
        return jdbc.sql("INSERT INTO customer (phone, name, segment, successful_purchases) VALUES (:p, :n, 'ONE_TIME', 1) RETURNING id")
                .param("p", phone).param("n", name).query(Long.class).single();
    }

    private void reading(long customerId, String intent, double conf, String ago) {
        long account = jdbc.sql("SELECT id FROM zalo_account ORDER BY id LIMIT 1").query(Long.class).single();
        long msg = jdbc.sql("INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at) VALUES (:a, :c, 'IN', 'KHACH', 'x', now() - (:d)::interval) RETURNING id")
                .param("a", account).param("c", customerId).param("d", ago).query(Long.class).single();
        jdbc.sql("""
                INSERT INTO inbox_second_reading (message_id, account_id, route, mode, model, prompt_version, deepseek_outcome, jev_intent, jev_intent_conf,
                    p_tu_choi, p_khieu_nai, p_muon_mua, p_cau_hoi, p_dong_y, p_khac, p_khong_ro, p_stop, p_human, p_safety, urgency, latency_ms)
                VALUES (:m, :a, 'JOINED', 'SHADOW', 'jev-1.14.0', 'v1', 'OK', :i, :c, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 10)""")
                .param("m", msg).param("a", account).param("i", intent).param("c", conf).update();
    }

    @Test
    void layNhanGanNhatCuaMoiKhachVaCoiDuoiDoChacLaChuaRo() {
        long a = customer("+84900000021", "A");
        long b = customer("+84900000022", "B");
        reading(a, "CAU_HOI", 0.9, "3 days");
        reading(a, "MUON_MUA", 0.95, "1 hour");
        reading(b, "MUON_MUA", 0.4, "1 hour");
        var m = intent.latest(java.util.List.of(a, b, 9999L));
        assertThat(m.get(a).code()).isEqualTo("MUON_MUA");
        assertThat(m.get(a).text()).isEqualTo("Sắp mua");
        assertThat(m.get(b).code()).isEqualTo("KHONG_RO");
        assertThat(m).doesNotContainKey(9999L);
    }

    @Test
    void hangDoiXepSapMuaTruocBoPhanNanVaKhachTuChoi() {
        long hoi = customer("+84900000031", "Hoi");
        long mua = customer("+84900000032", "Mua");
        long dongY = customer("+84900000033", "DongY");
        long phanNan = customer("+84900000034", "PhanNan");
        long tuChoi = customer("+84900000035", "TuChoi");
        long cu = customer("+84900000036", "Cu");
        reading(hoi, "CAU_HOI", 0.99, "1 hour");
        reading(mua, "MUON_MUA", 0.8, "1 hour");
        reading(dongY, "DONG_Y", 0.9, "1 hour");
        reading(phanNan, "KHIEU_NAI", 0.99, "1 hour");
        reading(tuChoi, "MUON_MUA", 0.99, "1 hour");
        reading(cu, "MUON_MUA", 0.99, "90 days");
        contacts.suppress(tuChoi, "test");
        assertThat(intent.queue(10)).extracting(BuyIntent.Lead::name).containsExactly("Mua", "DongY", "Hoi");
        assertThat(intent.queue(2)).hasSize(2);
    }
}
