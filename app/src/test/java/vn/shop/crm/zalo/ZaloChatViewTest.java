package vn.shop.crm.zalo;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Chữ cái trong ô tròn và giờ gọn ở danh sách trang Tin nhắn khách. */
class ZaloChatViewTest {

    private final ZaloChatView view = new ZaloChatView(null);

    @Test
    void chuCaiLaChuDauCuaTenGoi() {
        assertThat(view.initial("Trần Thị Bình")).isEqualTo("B");
        assertThat(view.initial("  hoàng đức ")).isEqualTo("Đ");
        assertThat(view.initial("Khách #48")).isNull();
        assertThat(view.initial("Khách chưa có tên")).isNull();
        assertThat(view.initial("Mai 99")).isNull();
        assertThat(view.initial(" ")).isNull();
        assertThat(view.initial(null)).isNull();
    }

    @Test
    void gioGonTheoNgay() {
        LocalDate today = LocalDate.of(2027, 1, 1);
        assertThat(ZaloChatView.shortTime(LocalDateTime.of(2027, 1, 1, 9, 5), today)).isEqualTo("09:05");
        assertThat(ZaloChatView.shortTime(LocalDateTime.of(2026, 12, 31, 9, 5), today)).isEqualTo("Hôm qua");
        assertThat(ZaloChatView.shortTime(LocalDateTime.of(2026, 12, 30, 9, 5), today)).isEqualTo("30/12/2026");
        assertThat(ZaloChatView.shortTime(LocalDateTime.of(2027, 1, 1, 9, 5), LocalDate.of(2027, 3, 1))).isEqualTo("01/01");
        assertThat(view.shortTime(null)).isEmpty();
    }
}
