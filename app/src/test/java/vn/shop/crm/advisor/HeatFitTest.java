package vn.shop.crm.advisor;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** "Điểm hợp mặc áo điều hòa": nhiệt độ cảm nhận, hạ bậc khi mưa lớn hoặc ẩm quá, lên bậc khi nắng nóng khô, trung bình các ngày gửi. */
class HeatFitTest {

    static final HeatFit.Config C = HeatFit.Config.DEFAULT;

    static HeatFit.DayInput day(double max, Integer humidity, Integer cloud, int rainyPercent) {
        Double feels = humidity == null ? null : HeatFit.feelsLike(max, humidity);
        return new HeatFit.DayInput(feels, humidity, cloud, rainyPercent, max);
    }

    @Test
    void nhietDoCamNhanTangTheoDoAmVaGanBangNhietDoThatKhiMat() {
        assertThat(HeatFit.feelsLike(20, 50)).isBetween(19.0, 20.5);
        assertThat(HeatFit.feelsLike(25, 80)).isBetween(25.0, 26.5);
        // cùng 33°C: càng ẩm càng bức
        assertThat(HeatFit.feelsLike(33, 40)).isLessThan(HeatFit.feelsLike(33, 70));
        assertThat(HeatFit.feelsLike(33, 70)).isLessThan(HeatFit.feelsLike(33, 90));
        // 30°C khô vừa phải ngang ngưỡng Hợp (31), 30°C ẩm 70% là khoảng 35 (Rất hợp)
        assertThat(HeatFit.feelsLike(30, 50)).isBetween(30.5, 31.5);
        assertThat(HeatFit.feelsLike(30, 70)).isBetween(34.5, 35.5);
    }

    @Test
    void bacCuaMotNgay() {
        assertThat(HeatFit.dayFit(day(30, 70, 60, 0), C)).isEqualTo("RAT_HOP");
        assertThat(HeatFit.dayFit(day(28, 75, 60, 0), C)).isEqualTo("HOP");
        assertThat(HeatFit.dayFit(day(25, 80, 60, 0), C)).isEqualTo("CHUA_HOP");
        // ẩm từ 90% hạ một bậc; mưa lớn từ 50% khách hạ một bậc; cả hai hạ hai bậc (không dưới Chưa hợp)
        assertThat(HeatFit.dayFit(day(30, 92, 60, 0), C)).isEqualTo("HOP");
        assertThat(HeatFit.dayFit(day(30, 70, 60, 50), C)).isEqualTo("HOP");
        assertThat(HeatFit.dayFit(day(30, 70, 60, 49), C)).isEqualTo("RAT_HOP");
        assertThat(HeatFit.dayFit(day(30, 92, 60, 80), C)).isEqualTo("CHUA_HOP");
        // nắng nóng khô: từ Hợp lên Rất hợp; không bị hạ mới được cộng
        assertThat(HeatFit.dayFit(day(30, 50, 20, 0), C)).isEqualTo("RAT_HOP");
        assertThat(HeatFit.dayFit(day(30, 50, 20, 60), C)).isEqualTo("CHUA_HOP"); // Hợp, mưa lớn hạ xuống, không được cộng
        // mát mà khô và quang thì không được cộng
        assertThat(HeatFit.dayFit(day(24, 40, 10, 0), C)).isEqualTo("CHUA_HOP");
        // mây chưa rõ thì không cộng
        assertThat(HeatFit.dayFit(day(30, 50, null, 0), C)).isEqualTo("HOP");
    }

    @Test
    void thieuDoAmThiChuaRoTruKhiQuaMat() {
        assertThat(HeatFit.dayFit(day(36, null, null, 0), C)).isNull();
        assertThat(HeatFit.dayFit(day(25.9, null, null, 0), C)).isEqualTo("CHUA_HOP");
        assertThat(HeatFit.dayFit(day(26, null, null, 0), C)).isNull();
    }

    @Test
    void khuVucLaTrungBinhCacNgayCoSoLieu() {
        // Rất hợp (2) và Chưa hợp (0): trung bình 1 = Hợp
        var mixed = HeatFit.forDays(List.of(day(30, 70, 60, 0), day(25, 80, 60, 0)), C);
        assertThat(mixed.fit()).isEqualTo("HOP");
        // hai Rất hợp một Hợp: 1,67 = Rất hợp
        assertThat(HeatFit.forDays(List.of(day(30, 70, 60, 0), day(30, 70, 60, 0), day(28, 75, 60, 0)), C).fit()).isEqualTo("RAT_HOP");
        // một Rất hợp hai Chưa hợp: 0,67 = Chưa hợp
        assertThat(HeatFit.forDays(List.of(day(30, 70, 60, 0), day(25, 80, 60, 0), day(24, 80, 60, 0)), C).fit()).isEqualTo("CHUA_HOP");
        // ngày chưa rõ không kéo điểm: chỉ tính ngày có số liệu
        assertThat(HeatFit.forDays(List.of(day(36, null, null, 0), day(30, 70, 60, 0)), C).fit()).isEqualTo("RAT_HOP");
        // không ngày nào rõ, hoặc không có ngày: chưa rõ
        assertThat(HeatFit.forDays(List.of(day(36, null, null, 0)), C).fit()).isNull();
        assertThat(HeatFit.forDays(List.of(), C).fit()).isNull();
        assertThat(HeatFit.forDays(List.of(), C).note()).contains("Chưa có đủ dự báo");
    }

    @Test
    void cauLyDoNoiRoSoLieuVaLyDoHaBac() {
        var very = HeatFit.forDays(List.of(day(33, 62, 60, 0)), C);
        assertThat(very.note()).startsWith("Rất hợp: nóng cảm nhận khoảng ").contains("°C").contains("độ ẩm khoảng 62%").contains("ít mưa").endsWith(".");
        var rainy = HeatFit.forDays(List.of(day(30, 70, 60, 70)), C);
        assertThat(rainy.fit()).isEqualTo("HOP");
        assertThat(rainy.note()).contains("mưa lớn ở nhiều nơi (hạ một bậc)").doesNotContain("ít mưa");
        var not = HeatFit.forDays(List.of(day(25, 80, 60, 0)), C);
        assertThat(not.note()).startsWith("Chưa hợp:").contains("cần từ 31°C");
        // hạ bậc mà nóng cảm nhận vẫn cao thì không ghi "cần từ 31°C" (dễ hiểu nhầm)
        var downgraded = HeatFit.forDays(List.of(day(30, 92, 60, 80)), C);
        assertThat(downgraded.fit()).isEqualTo("CHUA_HOP");
        assertThat(downgraded.note()).contains("hạ một bậc").doesNotContain("cần từ");
        var dry = HeatFit.forDays(List.of(day(30, 50, 20, 0)), C);
        assertThat(dry.note()).contains("nắng khô, áo mát nhất (lên một bậc)");
        var cold = HeatFit.forDays(List.of(day(22, null, null, 0)), C);
        assertThat(cold.note()).contains("nhiệt độ cao nhất chỉ khoảng 22°C");
    }

    @Test
    void nguongChinhDuocVaMucRatHopKhongThapHonMucHop() {
        var strict = new HeatFit.Config(55, 50, 90, 50);
        assertThat(HeatFit.forDays(List.of(day(33, 70, 60, 0)), strict).fit()).isEqualTo("CHUA_HOP");
        var odd = new HeatFit.Config(20, 31, 90, 50);
        assertThat(odd.veryFeels()).isEqualTo(31);
        assertThat(new HeatFit.Config(35, 31, 500, 0).humidPercent()).isEqualTo(100);
    }
}
