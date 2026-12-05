package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Báo ra ngoài khi có việc mới cần người thật: mỗi việc một lần, chỉ số lượng, giữ giờ yên lặng, gửi hỏng thì báo lại. */
class HandoffAlertTest extends AbstractPostgresTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired AppSettings settings;
    @Autowired ZaloInboundStore inbound;

    private final List<String> sent = new ArrayList<>();
    private boolean channelUp = true;
    private Instant now;
    private HandoffAlert alert;
    private long customer;

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return VN;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    @BeforeEach
    void setUp() {
        gio(10, 0);
        customer = jdbc.sql("INSERT INTO customer (phone, name, segment, successful_purchases) VALUES ('+84900000009', 'Khach Kin', 'ONE_TIME', 1) RETURNING id").query(Long.class).single();
        alert = new HandoffAlert(jdbc, settings, inbound, () -> text -> {
            if (channelUp) {
                sent.add(text);
            }
            return channelUp;
        }, clock);
    }

    private void gio(int hour, int minute) {
        now = LocalDateTime.of(2026, 12, 5, hour, minute).atZone(VN).toInstant();
    }

    private void viec(String uid) {
        jdbc.sql("INSERT INTO reply_draft (customer_id, zalo_uid, state, reason, inbound_text, inbound_at) "
                        + "VALUES (:c, :u, 'HANDOFF', 'NGOAI_PHAM_VI', 'Chữ kín của khách', now())")
                .param("c", customer).param("u", uid).update();
    }

    private void qua(int minutes) {
        now = now.plus(Duration.ofMinutes(minutes));
    }

    @Test
    void chuaDatKenhThiBaoLaTat() {
        assertThat(alert.on()).isTrue();
        assertThat(new HandoffAlert(jdbc, settings, inbound, () -> null, clock).on()).isFalse();
    }

    @Test
    void khongCoViecThiKhongBao() {
        alert.tick();
        assertThat(sent).isEmpty();
    }

    @Test
    void moiViecBaoMotLanVaChiCoSoLuong() {
        viec("8001");
        alert.tick();
        qua(10);
        alert.tick();
        assertThat(sent).containsExactly("Adh: có 1 việc mới cần người thật (đang chờ 1 việc). Mở trang \"Việc cần người thật xử lý\" trong Adh.");

        viec("8002");
        alert.tick();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1)).contains("có 1 việc mới").contains("đang chờ 2 việc")
                .doesNotContain("Khach").doesNotContain("900000009").doesNotContain("8002").doesNotContain("Chữ kín");
    }

    @Test
    void haiTinBaoCachNhauItNhatBaPhut() {
        viec("8001");
        alert.tick();
        viec("8002");
        qua(1);
        alert.tick();
        assertThat(sent).hasSize(1);
        qua(2);
        alert.tick();
        assertThat(sent).hasSize(2);
    }

    @Test
    void guiHongThiLanSauBaoLai() {
        channelUp = false;
        viec("8001");
        alert.tick();
        assertThat(sent).isEmpty();
        channelUp = true;
        qua(1);
        alert.tick();
        assertThat(sent).hasSize(1);
    }

    @Test
    void banDemGiuLaiToiBayGioSang() {
        gio(22, 0);
        viec("8001");
        alert.tick();
        gio(6, 59);
        alert.tick();
        assertThat(sent).isEmpty();
        gio(7, 0);
        alert.tick();
        assertThat(sent).hasSize(1);
    }

    @Test
    void viecDaDongDuocBoKhoiDanhSachNho() {
        viec("8001");
        alert.tick();
        jdbc.sql("UPDATE reply_draft SET state = 'DONE'").update();
        alert.tick();
        assertThat(settings.get(HandoffAlert.SEEN)).contains("");
    }
}
