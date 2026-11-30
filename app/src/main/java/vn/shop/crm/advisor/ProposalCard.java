package vn.shop.crm.advisor;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Phần tóm tắt cho thẻ duyệt đề xuất của AI: nhịp gửi (bao nhiêu ngày thì xong, ngày nào được gửi) và mức chắc ba bậc. Toàn bộ do MÃ tính từ con số
 * thật, không phải AI tự chấm, và chỉ để người đọc: không đổi chiến dịch tạo ra, không gửi gì, không gọi Zalo hay AI.
 */
public final class ProposalCard {

    /** Dưới chừng này khách đã nhắn ở khu vực thì chưa so sánh được (cùng ngưỡng với bảng kết quả đề xuất). */
    static final int MIN_HISTORY = ProposalService.Outcome.MIN_SENT;
    /** Dưới chừng này thì tỉ lệ còn nhiễu (cùng ngưỡng AI được dặn trong câu lệnh). */
    static final int NOISY_HISTORY = 20;

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");

    private ProposalCard() {
    }

    /** Một ngày trong dải ngày của chiến dịch: ON là ngày sẽ có tin gửi, SKIP là ngày không được gửi (ngoài thứ đã chọn), IDLE là ngày còn lại, không cần. */
    public record Day(String weekday, String date, String state) {
    }

    /**
     * @param sendDays    số ngày gửi cần để gửi hết lô theo hạn mức ngày
     * @param allowedDays số ngày được gửi trong khoảng đề xuất (đã trừ các thứ không được gửi)
     * @param capacity    số khách gửi được tối đa trong khoảng đề xuất
     * @param finishOn    ngày gửi cuối dự kiến (null nếu không có ngày nào được gửi)
     */
    public record Schedule(List<Day> days, int sendDays, int allowedDays, int capacity, LocalDate finishOn, boolean fits) {
        public String finishLabel() {
            return finishOn == null ? "" : finishOn.format(DAY);
        }
    }

    /** Mức chắc: THU (chưa có số liệu để so), CAN_DE_Y, hoặc CHAC (có số liệu). {@code css} là lớp màu của nhãn. */
    public record Light(String level, String label, String css, List<String> reasons) {
    }

    /** Nhịp gửi: lô chia đều theo hạn mức ngày qua các ngày được gửi, bắt đầu từ ngày bắt đầu. */
    public static Schedule schedule(LocalDate start, LocalDate end, Integer weekdays, int dailyCap, int willInvite) {
        int cap = Math.max(1, dailyCap);
        int need = willInvite <= 0 ? 0 : (willInvite + cap - 1) / cap;
        List<Day> days = new ArrayList<>();
        int allowed = 0;
        int used = 0;
        LocalDate finish = null;
        for (LocalDate d = start; !d.isAfter(end) && days.size() < 31; d = d.plusDays(1)) {
            boolean ok = weekdays == null || (weekdays & (1 << (d.getDayOfWeek().getValue() - 1))) != 0;
            String state;
            if (!ok) {
                state = "skip";
            } else {
                allowed++;
                if (used < need) {
                    used++;
                    finish = d;
                    state = "on";
                } else {
                    state = "idle";
                }
            }
            days.add(new Day(weekdayLabel(d.getDayOfWeek()), d.format(DAY), state));
        }
        return new Schedule(List.copyOf(days), need, allowed, allowed * cap, finish, need <= allowed);
    }

    /**
     * Dòng thời tiết của thẻ: áo điều hòa chỉ bán khi trời nóng. {@code hotTemp} là nhiệt độ cao nhất dự báo trung bình trong các ngày gửi (null = chưa rõ).
     */
    public static Light heat(Double hotTemp, int minHotTemp) {
        if (hotTemp == null) {
            return new Light("CHUA_RO", "Chưa rõ thời tiết", "warn",
                    List.of("Chưa có dự báo cho các ngày gửi, chưa biết trời có đủ nóng (cần từ " + minHotTemp + "°C) hay không."));
        }
        long t = Math.round(hotTemp);
        if (hotTemp < minHotTemp) {
            return new Light("KHONG_NONG", "Chưa đủ nóng", "bad",
                    List.of("Nhiệt độ cao nhất dự báo trung bình khoảng " + t + "°C, dưới mức " + minHotTemp + "°C cần để bán áo điều hòa."));
        }
        return new Light("NONG", "Đủ nóng", "ok",
                List.of("Nhiệt độ cao nhất dự báo trung bình khoảng " + t + "°C trong các ngày gửi (cần từ " + minHotTemp + "°C)."));
    }

    static String weekdayLabel(DayOfWeek d) {
        return d == DayOfWeek.SUNDAY ? "CN" : "T" + (d.getValue() + 1);
    }

    /**
     * Mức chắc theo số khách THẬT đã nhắn Tin 1 ở khu vực của đề xuất (bỏ số thử), AI có tự nhận cao hơn số liệu không, và số khách khớp so với lô.
     */
    public static Light light(long sentInArea, int matched, int batchSize, boolean confidenceCapped, Double hotTemp, int minHotTemp) {
        return light(sentInArea, matched, batchSize, confidenceCapped, hotTemp, minHotTemp, null);
    }

    /** Dưới chừng này khách đã thử thì tỉ lệ lỗi gửi còn nhiễu, không đưa vào mức chắc. */
    static final int MIN_RATE_TRIED = 10;
    /** Từ chừng này phần trăm khách nhắn không được trở lên thì hạ xuống "Cần để ý". */
    static final double HIGH_FAILURE_PERCENT = 30;

    /** Như trên, thêm tỉ lệ nhắn lỗi của khu vực (null nếu chưa có số liệu): lỗi cao thì số khách thật sự nhận được tin ít hơn lô. */
    public static Light light(long sentInArea, int matched, int batchSize, boolean confidenceCapped, Double hotTemp, int minHotTemp,
                              FailureStats.AreaRate rate) {
        List<String> weatherWhy = new ArrayList<>();
        boolean cold = false;
        if (hotTemp == null) {
            weatherWhy.add("Chưa rõ thời tiết ở các ngày gửi nên chưa biết trời có đủ nóng cho áo điều hòa không.");
        } else if (hotTemp < minHotTemp) {
            cold = true;
            weatherWhy.add("Nhiệt độ cao nhất dự báo chỉ khoảng " + Math.round(hotTemp) + "°C, dưới mức " + minHotTemp + "°C: áo điều hòa không hợp lúc này.");
        }
        if (cold) {
            return new Light("KHONG_NONG", "Chưa đủ nóng", "bad", List.copyOf(weatherWhy));
        }
        if (sentInArea < MIN_HISTORY) {
            List<String> why = new ArrayList<>();
            why.add("Khu vực này mới nhắn " + sentInArea + " khách (dưới " + MIN_HISTORY + "), chưa đủ số liệu để so sánh; xem như một lần thử.");
            why.addAll(weatherWhy);
            return new Light("THU", "Thử lần đầu", "info", List.copyOf(why));
        }
        List<String> why = new ArrayList<>(weatherWhy);
        if (sentInArea < NOISY_HISTORY) {
            why.add("Khu vực này mới nhắn " + sentInArea + " khách (dưới " + NOISY_HISTORY + "), tỉ lệ còn nhiễu.");
        }
        if (confidenceCapped) {
            why.add("AI tự nhận chắc hơn số liệu hiện có, hệ thống đã hạ độ tin cậy.");
        }
        if (matched < batchSize) {
            why.add("Hiện chỉ còn " + matched + " khách khớp, ít hơn lô " + batchSize + " AI đề xuất.");
        }
        if (rate != null && rate.tried() >= MIN_RATE_TRIED && rate.percent() >= HIGH_FAILURE_PERCENT) {
            why.add("Ở khu vực này " + Math.round(rate.percent()) + "% khách đã nhắn không nhận được tin (không có Zalo hoặc Zalo từ chối), nên số khách thật sự nhận được sẽ ít hơn lô.");
        }
        if (!why.isEmpty()) {
            return new Light("CAN_DE_Y", "Cần để ý", "warn", List.copyOf(why));
        }
        return new Light("CHAC", "Có số liệu", "ok", List.of("Khu vực đã nhắn " + sentInArea + " khách, đủ để so sánh."));
    }
}
