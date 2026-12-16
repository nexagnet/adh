package vn.shop.crm.invite;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GreetingNameTest {

    @Test
    void boXungHoDungDau() {
        assertThat(GreetingName.clean("Chị Thương")).isEqualTo("Thương");
        assertThat(GreetingName.clean("  bác   Hùng ")).isEqualTo("Hùng");
        assertThat(GreetingName.clean("A Tuấn")).isEqualTo("Tuấn");
        assertThat(GreetingName.clean("Cô Lan Anh")).isEqualTo("Lan Anh");
    }

    @Test
    void giuTenBinhThuong() {
        assertThat(GreetingName.clean("Nguyễn Thị Hoa")).isEqualTo("Nguyễn Thị Hoa");
        assertThat(GreetingName.clean("Lan")).isEqualTo("Lan");
        // Chỉ có một chữ trùng xưng hô thì đó là tên, giữ nguyên
        assertThat(GreetingName.clean("Anh")).isEqualTo("Anh");
    }

    @Test
    void tenLaThiBoHan() {
        assertThat(GreetingName.clean("L Hồng 66340")).isEmpty();
        assertThat(GreetingName.clean("Shop@abc")).isEmpty();
        assertThat(GreetingName.clean("H")).isEmpty();
        assertThat(GreetingName.clean("Một Hai Ba Bốn Năm Sáu")).isEmpty();
        assertThat(GreetingName.clean("   ")).isEmpty();
        assertThat(GreetingName.clean(null)).isEmpty();
    }
}
