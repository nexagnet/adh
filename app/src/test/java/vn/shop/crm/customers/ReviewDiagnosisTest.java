package vn.shop.crm.customers;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ExchangeMarkers;
import vn.shop.crm.customers.ReviewDiagnosis.Cause;
import vn.shop.crm.customers.ReviewDiagnosis.Evidence;
import vn.shop.crm.customers.ReviewDiagnosis.MapState;
import vn.shop.crm.shipping.Carrier;

import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Hồ sơ kiểm tra (không AI): nguyên nhân chi tiết suy ra từ bằng chứng có sẵn, chỉ đọc. */
class ReviewDiagnosisTest extends AbstractPostgresTest {

    @Autowired
    CustomerService customers;
    @Autowired
    ReviewDiagnosisService diagnoses;
    @Autowired
    ExchangeMarkers exchangeMarkers;
    @Autowired
    Clock clock;
    @Autowired
    WebApplicationContext context;

    private long batch;

    private LocalDateTime ago(int days) {
        return LocalDateTime.now(clock).minusDays(days);
    }

    private long shipment(Carrier carrier, String tracking, String phone, String rawStatus, String canonical, LocalDateTime createdOn) {
        if (batch == 0) {
            batch = jdbc.sql("""
                    INSERT INTO import_batch (carrier, filename, sha256, file_content) VALUES ('JT_EXPRESS','x','x','\\x00')
                    RETURNING id""").query(Long.class).single();
        }
        return jdbc.sql("""
                INSERT INTO shipment (carrier, tracking_no, order_ref, receiver_phone_raw, receiver_phone, raw_status,
                                      status_key, canonical_status, created_on, raw_payload, first_batch_id, last_batch_id)
                VALUES (:c, :t, :t, :p, :p, :s, :k, :cs, :cr, '{}'::jsonb, :b, :b) RETURNING id""")
                .param("c", carrier.name()).param("t", tracking).param("p", phone).param("s", rawStatus)
                .param("k", rawStatus.toLowerCase()).param("cs", canonical).param("cr", Timestamp.valueOf(createdOn))
                .param("b", batch).query(Long.class).single();
    }

    private void settlement(String periodCode, LocalDate to, String tracking, boolean signed, String cod, String returnFee) {
        long period = jdbc.sql("""
                INSERT INTO settlement_period (carrier, period_code, period_from, period_to, last_batch_id)
                VALUES ('JT_EXPRESS', :code, :from, :to, :b) ON CONFLICT (carrier, period_code) DO UPDATE SET period_to = :to
                RETURNING id""").param("code", periodCode).param("from", to.minusDays(2)).param("to", to).param("b", batch)
                .query(Long.class).single();
        jdbc.sql("""
                INSERT INTO settlement_line (period_id, tracking_no, signed_at, cod_collected, freight_fee, cod_fee, return_fee,
                                             partial_fee, adjustment, net_payable)
                VALUES (:p, :t, :signed, :cod, 0, 0, :ret, 0, 0, 0)""")
                .param("p", period).param("t", tracking).param("signed", signed ? Timestamp.valueOf(to.atStartOfDay()) : null)
                .param("cod", new java.math.BigDecimal(cod)).param("ret", new java.math.BigDecimal(returnFee)).update();
    }

    private ReviewDiagnosis of(String phone) {
        return diagnoses.forCustomer(phone).orElseThrow();
    }

    // ---------- quy tắc thuần ----------

    private static Evidence stale(Carrier carrier, int lines, boolean ret, boolean signed, boolean proven, LocalDate settlementTo,
                                  LocalDate createdOn, int age) {
        return new Evidence(1, carrier, false, "Đã lấy hàng", MapState.MAPPED_OTHER, 0, age, createdOn, 1, 0,
                lines, ret, signed, proven, settlementTo, null);
    }

    @Test
    void quyTacChonDungNguyenNhan() {
        LocalDate d = LocalDate.of(2026, 9, 1);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.VIETTEL_POST, 0, false, false, false, d, d, 100)).cause())
                .isEqualTo(Cause.NO_SETTLEMENT_SOURCE);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.JT_EXPRESS, 0, false, false, false, null, d, 100)).cause())
                .isEqualTo(Cause.NO_SETTLEMENT_FILE);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.JT_EXPRESS, 0, false, false, false, d.minusDays(10), d, 40)).cause())
                .isEqualTo(Cause.SETTLEMENT_NOT_REACHED);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.JT_EXPRESS, 0, false, false, false, d.plusDays(10), d, 40)).cause())
                .isEqualTo(Cause.SETTLEMENT_MISSING);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.JT_EXPRESS, 1, true, true, false, d, d, 40)).cause())
                .isEqualTo(Cause.SETTLEMENT_RETURN);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.JT_EXPRESS, 1, false, false, false, d, d, 40)).cause())
                .isEqualTo(Cause.SETTLEMENT_UNPROVEN);
        assertThat(ReviewDiagnosis.decide(stale(Carrier.JT_EXPRESS, 1, false, true, true, d, d, 40)).cause())
                .isEqualTo(Cause.SETTLEMENT_PROVEN_NOT_APPLIED);
    }

    @Test
    void trangThaiLaPhanBietChuaDichVaDaDatChuaXacDinh() {
        Evidence unmapped = new Evidence(1, Carrier.JT_EXPRESS, true, "Chờ xử lý", MapState.UNMAPPED, 8, 3, null, 1, 0,
                0, false, false, false, null, null);
        var d = ReviewDiagnosis.decide(unmapped);
        assertThat(d.cause()).isEqualTo(Cause.UNMAPPED_STATUS);
        assertThat(String.join(" ", d.evidence())).contains("Chờ xử lý").contains("7 đơn khác");
        assertThat(ReviewDiagnosis.decide(new Evidence(1, Carrier.JT_EXPRESS, true, "Chờ xử lý", MapState.MAPPED_UNKNOWN, 1, 3, null,
                1, 0, 0, false, false, false, null, null)).cause()).isEqualTo(Cause.MAPPED_UNKNOWN);
    }

    // ---------- có cơ sở dữ liệu ----------

    @Test
    void donKetKhongCoFileDoiSoatThiBaoChuaNhapDoiSoat() {
        shipment(Carrier.JT_EXPRESS, "J1", "+84911111111", "Đã lấy hàng", "IN_TRANSIT", ago(60));
        customers.recalculateAll();

        ReviewDiagnosis d = of("+84911111111");
        assertThat(d.cause()).isEqualTo(Cause.NO_SETTLEMENT_FILE);
        assertThat(d.href()).isEqualTo("/imports/settlement");
        assertThat(String.join(" ", d.evidence())).contains("Đã lấy hàng").contains("60 ngày");
    }

    @Test
    void donCoDongDoiSoatVaDonKhongCoTrongKyDoiSoatDaPhu() {
        shipment(Carrier.JT_EXPRESS, "J2", "+84922222222", "Đang giao", "IN_TRANSIT", ago(40));
        shipment(Carrier.JT_EXPRESS, "J3", "+84933333333", "Đang giao", "IN_TRANSIT", ago(40));
        shipment(Carrier.JT_EXPRESS, "J4", "+84944444444", "Đang giao", "IN_TRANSIT", ago(40));
        settlement("KY1", LocalDate.now(clock).minusDays(80), "ZZ-khac", true, "100000", "0"); // kỳ cũ hơn ngày tạo đơn
        settlement("KY2", LocalDate.now(clock).minusDays(5), "J3", false, "0", "0");          // có dòng, chưa ký nhận
        settlement("KY2", LocalDate.now(clock).minusDays(5), "J4", true, "0", "25000");        // có phí hoàn
        customers.recalculateAll();

        assertThat(of("+84922222222").cause()).isEqualTo(Cause.SETTLEMENT_MISSING); // kỳ gần nhất đã phủ qua ngày tạo đơn
        assertThat(of("+84933333333").cause()).isEqualTo(Cause.SETTLEMENT_UNPROVEN);
        ReviewDiagnosis returned = of("+84944444444");
        assertThat(returned.cause()).isEqualTo(Cause.SETTLEMENT_RETURN);
        assertThat(String.join(" ", returned.evidence())).contains("có phí hoàn");
    }

    @Test
    void doiSoatDaChungMinhGiaoNhungDonChuaNangThiBaoLechDuLieu() {
        shipment(Carrier.JT_EXPRESS, "J5", "+84955555555", "Đã lấy hàng", "IN_TRANSIT", ago(50));
        settlement("KY3", LocalDate.now(clock).minusDays(10), "J5", true, "250000", "0");
        customers.recalculateAll();

        assertThat(of("+84955555555").cause()).isEqualTo(Cause.SETTLEMENT_PROVEN_NOT_APPLIED);
    }

    @Test
    void viettelPostKhongCoDoiSoatVaDonCuKhongChanKhachCoDonMoiHon() {
        shipment(Carrier.VIETTEL_POST, "V1", "+84966666666", "Đã lấy hàng", "IN_TRANSIT", ago(120));
        // khách thứ hai: đơn kẹt cũ nhưng đã có đơn mới giao thành công => không còn cờ, không có hồ sơ
        shipment(Carrier.JT_EXPRESS, "J6", "+84977777777", "Đã lấy hàng", "IN_TRANSIT", ago(120));
        shipment(Carrier.JT_EXPRESS, "J7", "+84977777777", "Đã ký nhận", "DELIVERED", ago(10));
        customers.recalculateAll();

        assertThat(of("+84966666666").cause()).isEqualTo(Cause.NO_SETTLEMENT_SOURCE);
        assertThat(diagnoses.forCustomer("+84977777777")).isEmpty();
    }

    @Test
    void trangThaiLaChuaDichChoBietSoDonCungTrangThai() {
        shipment(Carrier.JT_EXPRESS, "U1", "+84988888888", "Chờ xử lý", "UNKNOWN", ago(3));
        shipment(Carrier.JT_EXPRESS, "U2", "+84999999999", "Chờ xử lý", "UNKNOWN", ago(2));
        customers.recalculateAll();

        ReviewDiagnosis d = of("+84988888888");
        assertThat(d.cause()).isEqualTo(Cause.UNMAPPED_STATUS);
        assertThat(String.join(" ", d.evidence())).contains("1 đơn khác");

        var summary = diagnoses.summary();
        assertThat(summary.total()).isEqualTo(2);
        assertThat(summary.groups()).singleElement().satisfies(g -> {
            assertThat(g.cause()).isEqualTo(Cause.UNMAPPED_STATUS);
            assertThat(g.customers()).isEqualTo(2);
        });
    }

    @Test
    void dauHieuDonDoiChiHienKhiChuShopDaKhaiTuKhoa() {
        shipment(Carrier.JT_EXPRESS, "D1", "+84900000001", "Đã lấy hàng", "IN_TRANSIT", ago(45));
        jdbc.sql("UPDATE shipment SET order_ref = 'DOI-0001' WHERE tracking_no = 'D1'").update();
        customers.recalculateAll();
        assertThat(of("+84900000001").exchangeHint()).isFalse();

        exchangeMarkers.save("doi-", "", "", "test");
        ReviewDiagnosis d = of("+84900000001");
        assertThat(d.exchangeHint()).isTrue();
        assertThat(String.join(" ", d.evidence())).contains("dấu hiệu đơn đổi");
    }

    @Test
    void trangKhachHienNguyenNhanChiTietVaBangTongHop() throws Exception {
        shipment(Carrier.JT_EXPRESS, "P1", "+84912121212", "Đã lấy hàng", "IN_TRANSIT", ago(70));
        customers.recalculateAll();
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = user("admin").roles("OWNER");

        long id = jdbc.sql("SELECT id FROM customer WHERE phone = '+84912121212'").query(Long.class).single();
        String detail = mvc.perform(get("/customers/" + id).with(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(detail).contains("Nguyên nhân chi tiết").contains(Cause.NO_SETTLEMENT_FILE.label().replace("&", "&amp;"))
                .contains("Nên làm").contains("/imports/settlement");

        String list = mvc.perform(get("/customers?review=true").with(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(list).contains("Vì sao khách bị gắn").contains(Cause.NO_SETTLEMENT_FILE.label().replace("&", "&amp;"));

        String all = mvc.perform(get("/customers").with(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(all).doesNotContain("Vì sao khách bị gắn");
    }
}
