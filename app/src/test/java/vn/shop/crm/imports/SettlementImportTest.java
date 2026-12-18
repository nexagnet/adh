package vn.shop.crm.imports;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.PrivacyService;
import vn.shop.crm.customers.CustomerService;
import vn.shop.crm.shipping.Carrier;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Nhập "Lịch sử đối soát" J&T: tiêu đề ở dòng 3 dưới "Mã khách hàng" và "Mã kỳ đối soát", dòng "Tổng" cuối file.
 * Toàn bộ dữ liệu trong test là dữ liệu giả.
 */
class SettlementImportTest extends AbstractPostgresTest {

    private static final String ORDER_HEADER = "Mã vận đơn,Trạng thái vận đơn,SĐT người nhận,Địa chỉ người nhận,"
            + "Tên người nhận,Địa chỉ hành chính,Nội dung hàng hóa,Thời gian tạo đơn,Trọng lượng tính phí,Cước phí,"
            + "Phương thức kết toán,Giao một phần,Tiền thu hộ COD,COD thực thu\n";
    private static final String SETTLEMENT_HEADER = "Mã vận đơn,Mã đơn KH,Tên người nhận,Số điện thoại người nhận,"
            + "Địa chỉ người nhận,Ngày Gửi Hàng,Thời gian Ký Nhận,Tiền COD đã ký nhận,Tiền cước PP_PM,Phí thu hộ COD,"
            + "Phí chuyển hoàn,Phí giao một phần,Điều chỉnh,Số tiền phải trả sau cấn trừ,Thời gian điều chỉnh,Ghi chú\n";

    @Autowired
    ImportService imports;
    @Autowired
    SettlementImportService settlements;
    @Autowired
    CustomerService customers;
    @Autowired
    PrivacyService privacy;
    @Autowired
    vn.shop.crm.shipping.StatusMappingService statuses;

    @BeforeEach
    void statuses() throws Exception {
        for (String file : List.of("V3__jt_status_mapping.sql", "V11__jt_more_statuses.sql")) {
            jdbc.sql(new String(getClass().getResourceAsStream("/db/migration/" + file).readAllBytes(),
                    StandardCharsets.UTF_8)).update();
        }
    }

    private void order(String tracking, String status, String phone) {
        String line = tracking + "," + status + "," + phone + ",\"12 Duong A\",Khach A,\"Phường 1, Quận 5, Hồ Chí Minh\","
                + "Ao,2026-10-20 09:30,1.0,20000,Nguoi gui tra,,300000,300000\n";
        long id = imports.createBatch(Carrier.JT_EXPRESS, "orders.csv", (ORDER_HEADER + line).getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    /** Một dòng vận đơn: mã, mã đơn KH, SĐT, ngày ký nhận, COD, cước, điều chỉnh, thực trả. */
    private static String row(String tracking, String ref, String phone, String signed, String cod, String freight,
                              String adjustment, String net) {
        return tracking + "," + ref + ",Khach A," + phone + ",\"12 Duong A\",2026-10-21 08:00:00," + signed + "," + cod + ","
                + freight + ",0,0,0," + adjustment + "," + net + ",,\n";
    }

    private static String period(String code, String footerCod, String footerNet, String... rows) {
        return "Mã khách hàng,KH0001\nMã kỳ đối soát," + code + "\n" + SETTLEMENT_HEADER + String.join("", rows)
                + "Tổng,,,,,,," + footerCod + ",,,,,," + footerNet + ",,\n";
    }

    private static ImportService.UploadedFile file(String name, String content) {
        return new ImportService.UploadedFile(name, content.getBytes(StandardCharsets.UTF_8));
    }

    private SettlementImportService.Report importFiles(ImportService.UploadedFile... files) {
        return settlements.commit(settlements.createBatch(List.of(files)));
    }

    @Test
    void docDungKyDoiSoatVaChiBoSungMaDonVaNgayKyNhanChoDonGiaoThanhCong() {
        order("861000000001", "Giao thành công", "0912345601");
        order("861000000002", "Kết thúc", "0912345602"); // trạng thái chưa rõ nghĩa
        String content = period("KH0001-20261021-1022", "600000", "560000",
                row("861000000001", "DH-100", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"),
                row("861000000002", "", "0912345602", "2026-10-22 11:00:00", "300000", "20000", "0", "280000"),
                row("861000000009", "", "0912345609", "", "0", "21000", "0", "-21000"));
        // tổng cuối file J&T ghi (560000) khác tổng cộng 3 dòng (539000): cố ý để kiểm cảnh báo
        var preview = settlements.preview(settlements.createBatch(List.of(file("KH0001-20261021-1022.csv", content))));

        assertThat(preview.validRows()).isEqualTo(3);
        assertThat(preview.matchedShipments()).isEqualTo(2);
        assertThat(preview.unknownShipments()).isEqualTo(1);
        assertThat(preview.orderRefToFill()).isEqualTo(1);
        assertThat(preview.deliveredOnToFill()).isEqualTo(1);
        // J&T đã thu COD sau khi ký nhận và không có phí hoàn: đơn "Kết thúc" sẽ được nâng lên Giao thành công
        assertThat(preview.upgradedToDelivered()).isEqualTo(1);
        assertThat(preview.upgradedByStatus()).containsEntry("Kết thúc", 1L);
        assertThat(preview.signedNotDelivered()).isZero();
        assertThat(preview.periods()).hasSize(1);
        var p = preview.periods().getFirst();
        assertThat(p.from()).isEqualTo(LocalDate.of(2026, 10, 21));
        assertThat(p.to()).isEqualTo(LocalDate.of(2026, 10, 22));
        assertThat(p.net()).isEqualByComparingTo("539000");
        assertThat(p.footerDiffers()).isTrue();
        assertThat(jdbc.sql("SELECT count(*) FROM settlement_line").query(Long.class).single()).isZero(); // xem trước chưa lưu gì

        var report = importFiles(file("KH0001-20261021-1022.csv", content));

        assertThat(report.customersRecalculated()).isEqualTo(2); // đơn 1 điền mã đơn + ngày, đơn 2 được nâng
        assertThat(jdbc.sql("SELECT order_ref FROM shipment WHERE tracking_no = '861000000001'")
                .query(String.class).single()).isEqualTo("DH-100");
        assertThat(jdbc.sql("SELECT to_char(delivered_on, 'YYYY-MM-DD HH24:MI:SS') FROM shipment WHERE tracking_no = '861000000001'")
                .query(String.class).single()).isEqualTo("2026-10-22 10:00:00");
        // đơn trạng thái chưa rõ nghĩa nhưng đối soát chứng minh đã giao: nâng lên DELIVERED, có ngày ký nhận và dấu đối soát
        assertThat(jdbc.sql("SELECT canonical_status FROM shipment WHERE tracking_no = '861000000002'")
                .query(String.class).single()).isEqualTo("DELIVERED");
        assertThat(jdbc.sql("SELECT settled_delivered FROM shipment WHERE tracking_no = '861000000002'")
                .query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT to_char(delivered_on, 'YYYY-MM-DD HH24:MI') FROM shipment WHERE tracking_no = '861000000002'")
                .query(String.class).single()).isEqualTo("2026-10-22 11:00");
        // không tạo đơn hay khách mới từ file đối soát
        assertThat(jdbc.sql("SELECT count(*) FROM shipment").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT sum(net_payable) FROM settlement_line").query(BigDecimal.class).single())
                .isEqualByComparingTo("539000");
    }

    /** File xlsx thật của J&T ghi ngày ký nhận bằng số seri Excel: vẫn phải nhận ra ngày và nâng đơn kẹt lên Giao thành công. */
    @Test
    void ngayKyNhanDangSoSeriExcelVanNangDonKet() {
        order("861000000071", "Đã lấy hàng", "0912345671");
        String content = period("KH0001-20261021-1022", "300000", "280000",
                row("861000000071", "", "0912345671", "46317.5", "300000", "20000", "0", "280000"));

        var preview = settlements.preview(settlements.createBatch(List.of(file("KH0001-20261021-1022.csv", content))));
        assertThat(preview.upgradedToDelivered()).isEqualTo(1);

        importFiles(file("KH0001-20261021-1022.csv", content));

        assertThat(canonical("861000000071")).isEqualTo("DELIVERED");
        assertThat(jdbc.sql("SELECT to_char(delivered_on, 'YYYY-MM-DD HH24:MI') FROM shipment WHERE tracking_no = '861000000071'")
                .query(String.class).single()).isEqualTo("2026-10-22 12:00");
    }

    private String canonical(String tracking) {
        return jdbc.sql("SELECT canonical_status FROM shipment WHERE tracking_no = :t").param("t", tracking)
                .query(String.class).single();
    }

    @Test
    void chiNangDonKhiCoBangChungThuCodVaKhongCoPhiHoan() {
        order("861000000011", "Đã lấy hàng", "0912345611");   // treo ở "đang vận chuyển" nhưng J&T đã thu COD: được nâng
        order("861000000012", "Kết thúc", "0912345612");      // J&T tính phí hoàn: không nâng
        order("861000000013", "Hủy", "0912345613");           // đã hủy: không bao giờ nâng
        order("861000000014", "Kết thúc", "0912345614");      // ký nhận nhưng COD = 0: chưa đủ bằng chứng
        order("861000000015", "Ký nhận chuyển hoàn", "0912345615"); // đã hoàn: không nâng
        String header = "Mã khách hàng,KH0001\nMã kỳ đối soát,KH0001-20261021-1022\n" + SETTLEMENT_HEADER;
        String rows = "861000000011,,A,0912345611,\"x\",2026-10-21 08:00:00,2026-10-22 10:00:00,300000,20000,0,0,0,0,280000,,\n"
                + "861000000012,,A,0912345612,\"x\",2026-10-21 08:00:00,2026-10-22 10:00:00,300000,20000,0,30000,0,0,250000,,\n"
                + "861000000013,,A,0912345613,\"x\",2026-10-21 08:00:00,2026-10-22 10:00:00,300000,20000,0,0,0,0,280000,,\n"
                + "861000000014,,A,0912345614,\"x\",2026-10-21 08:00:00,2026-10-22 10:00:00,0,20000,0,0,0,0,-20000,,\n"
                + "861000000015,,A,0912345615,\"x\",2026-10-21 08:00:00,2026-10-22 10:00:00,300000,20000,0,0,0,0,280000,,\n";
        importFiles(file("a.csv", header + rows + "Tổng,,,,,,,1200000,,,,,,1000000,,\n"));

        assertThat(canonical("861000000011")).isEqualTo("DELIVERED");
        assertThat(canonical("861000000012")).isEqualTo("UNKNOWN");
        assertThat(canonical("861000000013")).isEqualTo("CANCELLED");
        assertThat(canonical("861000000014")).isEqualTo("UNKNOWN");
        assertThat(canonical("861000000015")).isEqualTo("RETURNED");
        assertThat(jdbc.sql("SELECT count(*) FROM shipment WHERE settled_delivered").query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM shipment_status_history WHERE raw_status LIKE '%đối soát J&T%'")
                .query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void migrationV24NangDonDaCoDongDoiSoatTrongDuLieuCu() throws Exception {
        order("861000000031", "Kết thúc", "0912345631");
        order("861000000032", "Kết thúc", "0912345632");
        long batch = jdbc.sql("SELECT max(id) FROM import_batch").query(Long.class).single();
        long period = jdbc.sql("""
                INSERT INTO settlement_period (carrier, period_code, last_batch_id)
                VALUES ('JT_EXPRESS', 'KH0001-20261021-1022', :b) RETURNING id""").param("b", batch).query(Long.class).single();
        for (String[] l : new String[][]{{"861000000031", "300000", "0"}, {"861000000032", "300000", "30000"}}) {
            jdbc.sql("""
                    INSERT INTO settlement_line (period_id, tracking_no, signed_at, cod_collected, freight_fee, cod_fee,
                        return_fee, partial_fee, adjustment, net_payable)
                    VALUES (:p, :t, TIMESTAMP '2026-10-22 10:00:00', :cod, 0, 0, :ret, 0, 0, 0)""")
                    .param("p", period).param("t", l[0]).param("cod", new BigDecimal(l[1]))
                    .param("ret", new BigDecimal(l[2])).update();
        }
        String sql = new String(getClass().getResourceAsStream("/db/migration/V24__jt_gan_nghia_va_doi_soat.sql")
                .readAllBytes(), StandardCharsets.UTF_8);
        jdbc.sql(sql.substring(sql.indexOf("UPDATE shipment s\nSET"))).update(); // phần 3 của migration

        assertThat(canonical("861000000031")).isEqualTo("DELIVERED");
        assertThat(canonical("861000000032")).isEqualTo("UNKNOWN"); // có phí hoàn
    }

    private String segment(String phone) {
        return jdbc.sql("SELECT segment FROM customer").query(String.class).single(); // mỗi test chỉ có một khách
    }

    @Test
    void nangTheoDoiSoatLamKhachTuMotLanThanhHaiLanVaKhongBiNhapFileDonKeoLai() {
        order("861000000021", "Giao thành công", "0912345621");
        order("861000000022", "Kết thúc", "0912345621");      // cùng khách, đơn thứ hai chưa rõ nghĩa
        assertThat(segment("0912345621")).isEqualTo("ONE_TIME");
        importFiles(file("a.csv", period("KH0001-20261021-1022", "300000", "280000",
                row("861000000022", "", "0912345621", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"))));
        assertThat(canonical("861000000022")).isEqualTo("DELIVERED");
        assertThat(segment("0912345621")).isEqualTo("REPEAT");

        // nhập lại file đơn vẫn ghi "Kết thúc" (chưa gán nghĩa): không kéo đơn về chưa rõ
        order("861000000022", "Kết thúc", "0912345621");
        assertThat(canonical("861000000022")).isEqualTo("DELIVERED");
        assertThat(segment("0912345621")).isEqualTo("REPEAT");
        // chủ shop gán nghĩa "đang vận chuyển" cho "Kết thúc": bằng chứng đối soát vẫn giữ đơn là giao thành công
        statuses.assign(Carrier.JT_EXPRESS, "Kết thúc", vn.shop.crm.shipping.CanonicalStatus.IN_TRANSIT);
        assertThat(canonical("861000000022")).isEqualTo("DELIVERED");
        // nhưng nếu nghĩa mới là hủy thì hủy thắng, và cờ đối soát được bỏ để lần gán sau có tác dụng
        statuses.assign(Carrier.JT_EXPRESS, "Kết thúc", vn.shop.crm.shipping.CanonicalStatus.CANCELLED);
        assertThat(canonical("861000000022")).isEqualTo("CANCELLED");
        assertThat(jdbc.sql("SELECT settled_delivered FROM shipment WHERE tracking_no = '861000000022'")
                .query(Boolean.class).single()).isFalse();
        statuses.assign(Carrier.JT_EXPRESS, "Kết thúc", vn.shop.crm.shipping.CanonicalStatus.IN_TRANSIT);
        assertThat(canonical("861000000022")).isEqualTo("IN_TRANSIT");
        assertThat(segment("0912345621")).isEqualTo("ONE_TIME");
    }

    @Test
    void nhapLaiCungKyThayTheKyCuVaNhieuFileMotLan() {
        importFiles(file("a.csv", period("KH0001-20261021-1022", "300000", "280000",
                row("861000000001", "", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"))));
        var again = importFiles(
                file("a.csv", period("KH0001-20261021-1022", "300000", "280000",
                        row("861000000001", "", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"))),
                file("b.csv", period("KH0001-20261023-1025", "100000", "80000",
                        row("861000000002", "", "0912345602", "2026-10-24 10:00:00", "100000", "20000", "0", "80000"))));

        assertThat(again.periods()).hasSize(2);
        assertThat(again.periods().stream().filter(SettlementImportService.PeriodInfo::replacesExisting)).hasSize(1);
        assertThat(jdbc.sql("SELECT count(*) FROM settlement_period").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM settlement_line").query(Long.class).single()).isEqualTo(2);
        assertThat(settlements.periods()).extracting(SettlementImportService.PeriodInfo::code)
                .containsExactly("KH0001-20261023-1025", "KH0001-20261021-1022"); // mới nhất trước
        assertThat(settlements.latestPeriodEnd()).contains(LocalDate.of(2026, 10, 25));
        assertThat(settlements.periods().getFirst().footerDiffers()).isFalse();
    }

    @Test
    void kyQuaNamMoiTinhNgayCuoiSangNamSau() {
        assertThat(SettlementImportService.periodRange("KH-20261230-0102"))
                .containsExactly(LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 2));
        assertThat(SettlementImportService.periodRange("khong-dung-dang")).containsExactly(null, null);
    }

    @Test
    void dongDieuChinhVaGhiChuDuocLuuVaDongSaiCongThucDuocDem() {
        String content = "Mã khách hàng,KH0001\nMã kỳ đối soát,KH0001-20261116-1117\n" + SETTLEMENT_HEADER
                + "861000000001,,Khach A,0912345601,\"12 Duong A\",2026-11-08 08:00:00,,0,0,0,0,0,2160,2160,"
                + "2026-11-16 15:10:17,Cập nhật phí lưu kho\n"
                + "861000000002,,Khach A,0912345602,\"12 Duong A\",2026-11-08 08:00:00,,0,21000,0,0,0,0,-99,,\n"
                + "Tổng,,,,,,,0,,,,,,2061,,\n";
        var report = importFiles(file("x.csv", content));

        assertThat(report.validRows()).isEqualTo(2);
        assertThat(report.netMismatchLines()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT note FROM settlement_line WHERE tracking_no = '861000000001'")
                .query(String.class).single()).isEqualTo("Cập nhật phí lưu kho");
        assertThat(jdbc.sql("SELECT adjustment FROM settlement_line WHERE tracking_no = '861000000001'")
                .query(BigDecimal.class).single()).isEqualByComparingTo("2160");
    }

    @Test
    void khongLuuTenSdtDiaChiKhachVaXoaFileGocSauKhiXacNhan() {
        importFiles(file("a.csv", period("KH0001-20261021-1022", "300000", "280000",
                row("861000000001", "", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"))));

        assertThat(jdbc.sql("SELECT length(file_content) FROM import_batch WHERE kind = 'SETTLEMENT'")
                .query(Integer.class).single()).isZero();
        String everything = jdbc.sql("SELECT row_to_json(l)::text FROM settlement_line l").query(String.class).single()
                + jdbc.sql("SELECT row_to_json(p)::text FROM settlement_period p").query(String.class).single();
        assertThat(everything).doesNotContain("Khach A").doesNotContain("0912345601").doesNotContain("Duong A");
    }

    @Test
    void khachDaYeuCauXoaThiBoQuaDongVaXoaKhachThiXoaLuonDongDoiSoat() {
        order("861000000001", "Giao thành công", "0912345601");
        order("861000000002", "Giao thành công", "0912345602");
        String content = period("KH0001-20261021-1022", "600000", "560000",
                row("861000000001", "", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"),
                row("861000000002", "", "0912345602", "2026-10-22 11:00:00", "300000", "20000", "0", "280000"));
        importFiles(file("a.csv", content));
        assertThat(jdbc.sql("SELECT count(*) FROM settlement_line").query(Long.class).single()).isEqualTo(2);

        long customerId = customers.search(null, false, "0912345601", 1, 10).items().getFirst().id();
        privacy.erase(customerId, LocalDate.of(2026, 11, 22), "test");
        assertThat(jdbc.sql("SELECT tracking_no FROM settlement_line").query(String.class).list())
                .containsExactly("861000000002");

        // nhập lại kỳ đó: dòng của khách đã xóa không quay lại
        var report = importFiles(file("a.csv", content));
        assertThat(report.erasedRows()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT tracking_no FROM settlement_line").query(String.class).list())
                .containsExactly("861000000002");
    }

    @Test
    void khongLanVaoDanhSachNhapDonVaMocCanXuatFile() {
        importFiles(file("a.csv", period("KH0001-20261021-1022", "300000", "280000",
                row("861000000001", "", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"))));

        assertThat(imports.list()).isEmpty();
        assertThat(imports.staleCarriers(1)).isEmpty();
    }

    @Test
    void tuChoiFileKhongPhaiDoiSoatVaFileDoiSoatNhapNhamODonHang() {
        String orders = ORDER_HEADER + "861000000001,Giao thành công,0912345601,\"12 Duong A\",Khach A,,Ao,2026-10-20 09:30,1,2,3,,4,5\n";
        assertThatThrownBy(() -> settlements.createBatch(List.of(file("don.csv", orders))))
                .isInstanceOf(ImportException.class).hasMessageContaining("Mã kỳ đối soát");

        String settlement = period("KH0001-20261021-1022", "300000", "280000",
                row("861000000001", "", "0912345601", "2026-10-22 10:00:00", "300000", "20000", "0", "280000"));
        assertThatThrownBy(() -> imports.createBatch(Carrier.JT_EXPRESS, "doisoat.csv",
                settlement.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(ImportException.class).hasMessageContaining("Lịch sử đối soát");
    }

    @Test
    void baoLoiRoRangKhiThieuCotBatBuoc() {
        String content = "Mã khách hàng,KH0001\nMã kỳ đối soát,KH0001-20261021-1022\n"
                + "Mã vận đơn,Mã đơn KH,Tiền COD đã ký nhận\n861000000001,,300000\n";
        assertThatThrownBy(() -> settlements.createBatch(List.of(file("x.csv", content))))
                .isInstanceOf(ImportException.class).hasMessageContaining("thiếu cột")
                .hasMessageContaining("Tiền cước PP_PM");
    }

    @Test
    void dongSoTienSaiBiLoaiVaMaVanDonThieuBiLoai() {
        String content = "Mã khách hàng,KH0001\nMã kỳ đối soát,KH0001-20261021-1022\n" + SETTLEMENT_HEADER
                + "861000000001,,Khach A,0912345601,\"12 Duong A\",2026-10-21 08:00:00,,abc,20000,0,0,0,0,1,,\n"
                + ",,Khach A,0912345602,\"12 Duong A\",2026-10-21 08:00:00,,0,0,0,0,0,0,0,,\n"
                + "861000000003,,Khach A,0912345603,\"12 Duong A\",2026-10-21 08:00:00,,\"1.234.567\",0,0,0,0,0,\"1.234.567\",,\n";
        var report = importFiles(file("x.csv", content));

        assertThat(report.totalRows()).isEqualTo(3);
        assertThat(report.validRows()).isEqualTo(1);
        assertThat(report.errorRows()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT cod_collected FROM settlement_line").query(BigDecimal.class).single())
                .isEqualByComparingTo("1234567");
        assertThat(jdbc.sql("SELECT code FROM import_error ORDER BY row_number").query(String.class).list())
                .containsExactly("INVALID_AMOUNT", "MISSING_TRACKING");
    }
}
