package vn.shop.crm.advisor;

import java.util.ArrayList;
import java.util.List;

/**
 * "Điểm hợp mặc áo điều hòa" của một khu vực trong các ngày gửi (chủ shop duyệt 30/11/2026). Áo điều hòa chỉ bán khi trời NÓNG, nhưng nóng hay không
 * không chỉ do nhiệt độ: trời ẩm thì cảm giác nóng hơn, mưa lớn hoặc ẩm gần bão hòa thì áo kém mát và pin, quạt gặp nước.
 *
 * <p>Cách tính (đơn giản, giải thích được, ngưỡng chỉnh ở {@link Config}):
 * <ol>
 *   <li>Nhiệt độ CẢM NHẬN (chỉ số nóng bức) từ nhiệt độ cao nhất và độ ẩm lúc nóng nhất: từ 35°C là bậc 2 (Rất hợp), từ 31°C là bậc 1 (Hợp), dưới đó là bậc 0 (Chưa hợp).</li>
 *   <li>Mưa lớn ở nhiều nơi (từ 50% khách ở tỉnh có ngày mưa từ 10 mm): hạ một bậc. Ẩm từ 90%: hạ một bậc (mồ hôi khó bay hơi).</li>
 *   <li>Nắng nóng khô (ẩm dưới 60%, mây dưới 50%), khi không bị hạ và đã từ bậc Hợp: tăng một bậc.</li>
 *   <li>Cả khu vực: trung bình bậc các ngày gửi có số liệu; từ 1,5 là Rất hợp, từ 1 là Hợp, dưới 1 là Chưa hợp. Không ngày nào có số liệu thì Chưa rõ.</li>
 * </ol>
 * Thiếu độ ẩm thì không tính được nhiệt độ cảm nhận: ghi Chưa rõ (không bao giờ xanh), trừ khi nhiệt độ cao nhất đã quá thấp ({@link #COLD_WITHOUT_HUMIDITY})
 * thì chắc chắn Chưa hợp. Lớp này thuần tính toán, không đọc cơ sở dữ liệu, không gọi ra ngoài.
 */
public final class HeatFit {

    /** Mã nhãn lưu trong cơ sở dữ liệu và gửi cho AI. Chưa rõ là null. */
    public static final String VERY = "RAT_HOP";
    public static final String FIT = "HOP";
    public static final String NOT = "CHUA_HOP";

    /** Thiếu độ ẩm mà nhiệt độ cao nhất dưới mức này (°C) thì chắc chắn chưa đủ nóng, không cần độ ẩm để biết. */
    static final double COLD_WITHOUT_HUMIDITY = 26;
    /** Ẩm dưới mức này (%) và mây dưới mức kế tiếp (%) là "nắng nóng khô". */
    static final int DRY_BELOW = 60;
    static final int CLEAR_BELOW = 50;
    static final int MAX_NOTE = 230;

    private HeatFit() {
    }

    /**
     * Ngưỡng chỉnh được (APP_ADVISOR_HEAT_*). Trong số liệu gửi AI để AI biết mức, nhưng việc loại đề xuất là của mã.
     *
     * @param veryFeels    nhiệt độ cảm nhận (°C) từ mức này là Rất hợp
     * @param fitFeels     nhiệt độ cảm nhận (°C) từ mức này là Hợp
     * @param humidPercent độ ẩm (%) từ mức này thì hạ một bậc
     * @param rainyPercent % khách ở tỉnh có ngày mưa lớn từ mức này thì hạ một bậc
     */
    public record Config(int veryFeels, int fitFeels, int humidPercent, int rainyPercent) {
        public static final Config DEFAULT = new Config(35, 31, 90, 50);

        public Config {
            humidPercent = Math.max(1, Math.min(100, humidPercent));
            rainyPercent = Math.max(1, Math.min(100, rainyPercent));
            veryFeels = Math.max(veryFeels, fitFeels);
        }
    }

    /**
     * Số liệu một ngày của khu vực. {@code feels} null nếu chưa có độ ẩm.
     *
     * @param maxTemp nhiệt độ cao nhất dự báo (°C), trung bình theo số khách
     */
    public record DayInput(Double feels, Integer humidity, Integer cloud, int rainyPercent, double maxTemp) {
    }

    /** Kết quả cả khu vực: {@code fit} là {@link #VERY}, {@link #FIT}, {@link #NOT} hoặc null (chưa rõ); {@code note} là một câu cho người đọc. */
    public record Verdict(String fit, String note) {
    }

    /**
     * Nhiệt độ cảm nhận (°C) theo chỉ số nóng bức của cơ quan khí tượng Mỹ (Rothfusz): nhiệt độ không khí và độ ẩm tương đối. Dưới khoảng 27°C
     * công thức đơn giản cho kết quả gần bằng nhiệt độ thật.
     */
    public static double feelsLike(double tempC, double humidityPercent) {
        double t = tempC * 9.0 / 5.0 + 32.0;
        double rh = Math.max(0, Math.min(100, humidityPercent));
        double hi = 0.5 * (t + 61.0 + (t - 68.0) * 1.2 + rh * 0.094);
        if ((hi + t) / 2.0 >= 80.0) {
            hi = -42.379 + 2.04901523 * t + 10.14333127 * rh - 0.22475541 * t * rh - 0.00683783 * t * t
                    - 0.05481717 * rh * rh + 0.00122874 * t * t * rh + 0.00085282 * t * rh * rh - 0.00000199 * t * t * rh * rh;
            if (rh < 13 && t >= 80 && t <= 112) {
                hi -= ((13 - rh) / 4.0) * Math.sqrt((17 - Math.abs(t - 95)) / 17.0);
            } else if (rh > 85 && t >= 80 && t <= 87) {
                hi += ((rh - 85) / 10.0) * ((87 - t) / 5.0);
            }
        }
        return Math.round((hi - 32.0) * 5.0 / 9.0 * 10.0) / 10.0;
    }

    /** Bậc của một ngày: 2 Rất hợp, 1 Hợp, 0 Chưa hợp, -1 chưa rõ (không đủ số liệu để nói). */
    static int level(DayInput d, Config c) {
        if (d.feels() == null) {
            return d.maxTemp() < COLD_WITHOUT_HUMIDITY ? 0 : -1;
        }
        int base = d.feels() >= c.veryFeels() ? 2 : d.feels() >= c.fitFeels() ? 1 : 0;
        int down = (rainy(d, c) ? 1 : 0) + (humid(d, c) ? 1 : 0);
        if (down > 0) {
            return Math.max(0, base - down);
        }
        return base >= 1 && drySun(d) ? 2 : base;
    }

    /** Nhãn của một ngày ({@link #VERY}, {@link #FIT}, {@link #NOT}) hoặc null nếu chưa rõ. */
    public static String dayFit(DayInput d, Config c) {
        return code(level(d, c));
    }

    private static String code(int level) {
        return level < 0 ? null : level >= 2 ? VERY : level == 1 ? FIT : NOT;
    }

    private static boolean rainy(DayInput d, Config c) {
        return d.rainyPercent() >= c.rainyPercent();
    }

    private static boolean humid(DayInput d, Config c) {
        return d.humidity() != null && d.humidity() >= c.humidPercent();
    }

    private static boolean drySun(DayInput d) {
        return d.humidity() != null && d.cloud() != null && d.humidity() < DRY_BELOW && d.cloud() < CLEAR_BELOW;
    }

    /** Điểm của cả khu vực qua các ngày gửi (đã lọc ngày có dự báo). Danh sách rỗng hoặc không ngày nào rõ thì chưa rõ. */
    public static Verdict forDays(List<DayInput> days, Config c) {
        int known = 0;
        int sum = 0;
        int feelsDays = 0;
        double feelsSum = 0;
        int humDays = 0;
        double humSum = 0;
        double maxSum = 0;
        int rainyDays = 0;
        int humidDays = 0;
        int dryDays = 0;
        for (DayInput d : days) {
            int level = level(d, c);
            if (level < 0) {
                continue;
            }
            known++;
            sum += level;
            maxSum += d.maxTemp();
            if (d.feels() != null) {
                feelsDays++;
                feelsSum += d.feels();
            }
            if (d.humidity() != null) {
                humDays++;
                humSum += d.humidity();
            }
            if (rainy(d, c)) {
                rainyDays++;
            }
            if (humid(d, c)) {
                humidDays++;
            }
            if (d.feels() != null && level(d, c) >= 1 && drySun(d) && !rainy(d, c) && !humid(d, c)) {
                dryDays++;
            }
        }
        if (known == 0) {
            return new Verdict(null, "Chưa có đủ dự báo (nhiệt độ và độ ẩm) cho các ngày gửi nên chưa biết trời có hợp mặc áo điều hòa không.");
        }
        String fit = 2 * sum >= 3 * known ? VERY : sum >= known ? FIT : NOT;
        List<String> parts = new ArrayList<>();
        if (feelsDays > 0) {
            parts.add("nóng cảm nhận khoảng " + Math.round(feelsSum / feelsDays) + "°C");
        } else {
            parts.add("nhiệt độ cao nhất chỉ khoảng " + Math.round(maxSum / known) + "°C");
        }
        if (humDays > 0) {
            parts.add("độ ẩm khoảng " + Math.round(humSum / humDays) + "%");
        }
        boolean extra = false;
        if (rainyDays * 2 >= known) {
            parts.add("mưa lớn ở nhiều nơi (hạ một bậc)");
            extra = true;
        }
        if (humidDays * 2 >= known) {
            parts.add("ẩm rất cao nên mồ hôi khó bay hơi (hạ một bậc)");
            extra = true;
        }
        if (dryDays * 2 >= known) {
            parts.add("nắng khô, áo mát nhất (lên một bậc)");
            extra = true;
        }
        if (!extra && !NOT.equals(fit)) {
            parts.add("ít mưa");
        }
        if (NOT.equals(fit) && !extra) {
            parts.add("cần từ " + c.fitFeels() + "°C");
        }
        String note = label(fit) + ": " + String.join(", ", parts) + ".";
        return new Verdict(fit, note.length() <= MAX_NOTE ? note : note.substring(0, MAX_NOTE - 1) + "…");
    }

    /** Nhãn tiếng Việt cho người đọc; null (chưa rõ) là "Chưa rõ thời tiết". */
    public static String label(String fit) {
        if (VERY.equals(fit)) {
            return "Rất hợp";
        }
        if (FIT.equals(fit)) {
            return "Hợp";
        }
        if (NOT.equals(fit)) {
            return "Chưa hợp";
        }
        return "Chưa rõ thời tiết";
    }
}
