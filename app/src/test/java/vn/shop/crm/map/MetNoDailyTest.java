package vn.shop.crm.map;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** Dự báo nhiều ngày từ chuỗi MET Norway: nhóm theo ngày giờ Việt Nam, nhiệt độ thấp nhất/cao nhất, tổng mưa; bỏ ngày chỉ có một mốc. */
class MetNoDailyTest {

    private static String entry(String time, double temp, Double rain1h, Double rain6h) {
        return entry(time, temp, rain1h, rain6h, null, 50);
    }

    private static String entry(String time, double temp, Double rain1h, Double rain6h, Double humidity, double cloud) {
        StringBuilder sb = new StringBuilder("{\"time\":\"" + time + "\",\"data\":{\"instant\":{\"details\":{\"air_temperature\":" + temp
                + (humidity == null ? "" : ",\"relative_humidity\":" + humidity) + ",\"cloud_area_fraction\":" + cloud + "}}");
        if (rain1h != null) {
            sb.append(",\"next_1_hours\":{\"summary\":{\"symbol_code\":\"cloudy\"},\"details\":{\"precipitation_amount\":").append(rain1h).append("}}");
        }
        if (rain6h != null) {
            sb.append(",\"next_6_hours\":{\"summary\":{\"symbol_code\":\"rain\"},\"details\":{\"precipitation_amount\":").append(rain6h).append("}}");
        }
        return sb.append("}}").toString();
    }

    @Test
    void gomTheoNgayGioVietNamVaBoNgayChiCoMotMoc() {
        // 17:00Z là 00:00 giờ Việt Nam của ngày hôm sau
        String json = "{\"properties\":{\"timeseries\":[" + String.join(",",
                entry("2026-11-24T00:00:00Z", 25.0, 0.5, null),   // 24/11 07:00
                entry("2026-11-24T06:00:00Z", 31.0, 1.0, null),   // 24/11 13:00
                entry("2026-11-24T16:00:00Z", 24.0, 0.0, null),   // 24/11 23:00
                entry("2026-11-24T17:00:00Z", 23.0, null, 8.0),   // 25/11 00:00, mốc 6 giờ
                entry("2026-11-25T05:00:00Z", 33.0, null, 4.0),   // 25/11 12:00
                entry("2026-11-25T17:00:00Z", 22.0, null, 1.0))   // 26/11 00:00, chỉ một mốc trong ngày
                + "]}}";
        Optional<Forecast> f = MetNoWeatherClient.parse(json, OffsetDateTime.parse("2026-11-24T00:00:00Z"));
        assertThat(f).isPresent();
        var days = f.get().daily();
        assertThat(days).hasSize(2);
        // không có độ ẩm trong nguồn thì để trống (null), mây ban ngày (9 đến 16 giờ Việt Nam) lấy trung bình các mốc trong khung đó
        assertThat(days.get(0)).isEqualTo(new Forecast.Day(LocalDate.of(2026, 11, 24), 24.0, 31.0, 1.5, null, 50.0));
        assertThat(days.get(1)).isEqualTo(new Forecast.Day(LocalDate.of(2026, 11, 25), 23.0, 33.0, 12.0, null, 50.0));
    }

    @Test
    void docDoAmLucNongNhatVaMayBanNgay() {
        String json = "{\"properties\":{\"timeseries\":[" + String.join(",",
                entry("2026-11-24T00:00:00Z", 25.0, 0.5, null, 85.0, 90),   // 24/11 07:00, ngoài khung mây ban ngày
                entry("2026-11-24T04:00:00Z", 31.0, 1.0, null, 62.4, 20),   // 24/11 11:00, nóng nhất
                entry("2026-11-24T07:00:00Z", 30.0, 0.0, null, 70.0, 40),   // 24/11 14:00
                entry("2026-11-24T16:00:00Z", 24.0, 0.0, null, 95.0, 100))  // 24/11 23:00, ngoài khung
                + "]}}";
        var day = MetNoWeatherClient.parse(json, OffsetDateTime.parse("2026-11-24T00:00:00Z")).orElseThrow().daily().getFirst();
        assertThat(day.maxTemp()).isEqualTo(31.0);
        assertThat(day.humidity()).isEqualTo(62.0);   // độ ẩm tại mốc nóng nhất, làm tròn
        assertThat(day.cloud()).isEqualTo(30.0);      // (20 + 40) / 2
    }

    @Test
    void duBaoLuuTuBanCuKhongCoDoAmThiDocRaNull() {
        // bản cũ chỉ lưu 4 phần tử mỗi ngày
        var days = Forecast.dailyFromJson("[[\"2026-11-24\",24.0,31.0,1.5]]");
        assertThat(days).containsExactly(new Forecast.Day(LocalDate.of(2026, 11, 24), 24.0, 31.0, 1.5));
        assertThat(days.getFirst().humidity()).isNull();
        var full = java.util.List.of(new Forecast.Day(LocalDate.of(2026, 11, 24), 24.0, 31.0, 1.5, 70.0, 35.0));
        assertThat(Forecast.dailyFromJson(Forecast.dailyToJson(full))).isEqualTo(full);
    }

    @Test
    void luuVaDocLaiDuBaoNgay() {
        var days = java.util.List.of(new Forecast.Day(LocalDate.of(2026, 11, 24), 24.0, 31.0, 1.5));
        assertThat(Forecast.dailyFromJson(Forecast.dailyToJson(days))).isEqualTo(days);
        assertThat(Forecast.dailyFromJson(null)).isEmpty();
        assertThat(Forecast.dailyFromJson("không phải json")).isEmpty();
    }
}
