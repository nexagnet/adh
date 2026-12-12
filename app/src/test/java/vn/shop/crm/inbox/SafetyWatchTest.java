package vn.shop.crm.inbox;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Cảnh báo nguy cơ an toàn pin: chỉ đọc dòng Jev đã ghi, hiện cho tới khi người thật bấm "Đã xem", không đổi gì khác. */
class SafetyWatchTest extends AbstractPostgresTest {

    @Autowired SafetyWatch watch;

    private long customer() {
        return jdbc.sql("INSERT INTO customer (phone, name, segment, successful_purchases) VALUES ('+84900000010', 'Khach An Toan', 'ONE_TIME', 1) RETURNING id")
                .query(Long.class).single();
    }

    private long reading(long customerId, double safety, String daysAgo) {
        long account = jdbc.sql("SELECT id FROM zalo_account ORDER BY id LIMIT 1").query(Long.class).single();
        long msg = jdbc.sql("INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at) VALUES (:a, :c, 'IN', 'KHACH', 'x', now() - (:d)::interval) RETURNING id")
                .param("a", account).param("c", customerId).param("d", daysAgo).query(Long.class).single();
        return jdbc.sql("""
                INSERT INTO inbox_second_reading (message_id, account_id, route, mode, model, prompt_version, deepseek_outcome, jev_intent, jev_intent_conf,
                    p_tu_choi, p_khieu_nai, p_muon_mua, p_cau_hoi, p_dong_y, p_khac, p_khong_ro, p_stop, p_human, p_safety, urgency, latency_ms)
                VALUES (:m, :a, 'ACTIVE', 'SHADOW', 'jev-1.14.0', 'v1', 'OK', 'KHIEU_NAI', 0.9, 0, 0.9, 0, 0, 0, 0, 0, 0, 0.5, :s, 2, 10) RETURNING id""")
                .param("m", msg).param("a", account).param("s", safety).query(Long.class).single();
    }

    @Test
    void chiHienTinTuNguongTroLenVaTrongMuoiBonNgay() {
        long c = customer();
        long cao = reading(c, 0.95, "1 hour");
        reading(c, 0.5, "1 hour");
        reading(c, 0.99, "20 days");
        assertThat(watch.open()).extracting(SafetyWatch.Alert::readingId).containsExactly(cao);
        assertThat(watch.openCount()).isEqualTo(1);
    }

    @Test
    void daXemThiHetCanhBaoVaBamLaiKhongLam() {
        long id = reading(customer(), 0.97, "1 hour");
        assertThat(watch.seen(id)).isTrue();
        assertThat(watch.open()).isEmpty();
        assertThat(watch.seen(id)).isFalse();
    }
}
