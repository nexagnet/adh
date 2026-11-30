package vn.shop.crm.advisor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.invite.InviteService;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bản tổng hợp ẨN DANH đưa cho AI đề xuất chiến dịch (D21): đếm đúng, ẩn vùng ít khách, thời tiết trung bình theo số khách, và QUAN TRỌNG NHẤT
 * không có dữ liệu cá nhân nào lọt vào chuỗi JSON gửi đi.
 */
class AdvisorSnapshotTest extends AbstractPostgresTest {

    @Autowired AdvisorSnapshotService service;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;

    private long insert(int n, String province, String lastOrder) {
        return jdbc.sql("""
                INSERT INTO customer (phone, name, address, segment, successful_purchases, province, last_order_on)
                VALUES (:phone, :name, :address, 'ONE_TIME', 1, :province, CAST(:last AS timestamp)) RETURNING id""")
                .param("phone", String.format("+84900000%03d", n))
                .param("name", "Nguyen Van BiMat" + n)
                .param("address", "So " + n + " Duong BiMat Xa Z")
                .param("province", province, java.sql.Types.VARCHAR)
                .param("last", lastOrder, java.sql.Types.VARCHAR).query(Long.class).single();
    }

    private String ago(int days) {
        return jdbc.sql("SELECT to_char(now() AT TIME ZONE 'Asia/Ho_Chi_Minh' - make_interval(days => :d), 'YYYY-MM-DD HH24:MI:SS')")
                .param("d", days).query(String.class).single();
    }

    private final List<Long> hcm = new ArrayList<>();

    @BeforeEach
    void seed() {
        int n = 0;
        // TP.HCM: 12 khách; mua cách đây 10, 60, 120, 300 ngày và một khách chưa có ngày mua
        int[] ages = {10, 10, 10, 60, 60, 60, 120, 120, 120, 300, 300, -1};
        for (int age : ages) {
            hcm.add(insert(++n, "tphcm", age < 0 ? null : ago(age)));
        }
        for (int i = 0; i < 5; i++) {
            insert(++n, "binh-duong", ago(5));
        }
        for (int i = 0; i < 4; i++) {
            insert(++n, "ha-giang", ago(5));
        }
        for (int i = 0; i < 2; i++) {
            insert(++n, null, ago(5));
        }
        // duyệt 6 khách TP.HCM (đủ điều kiện mời)
        for (int i = 0; i < 6; i++) {
            contacts.approve(hcm.get(i));
        }
    }

    private void forecast(String province, double min, double max, double rain) {
        jdbc.sql("""
                INSERT INTO weather_forecast (province, min_temp, max_temp, symbol, hourly, expires_at)
                VALUES (:p, :min, :max, 'cloudy', CAST(:h AS jsonb), now() + interval '3 hours')""")
                .param("p", province).param("min", min).param("max", max)
                .param("h", "[[1700000000," + min + "," + rain + ",50,\"cloudy\"]]").update();
    }

    @Test
    void demDungKhachDoMoiVaKhoKhachMoi() {
        AdvisorSnapshot s = service.build();

        assertThat(s.overall().customers()).isEqualTo(23);
        assertThat(s.overall().oneTime()).isEqualTo(23);
        assertThat(s.overall().unknownRegion()).isEqualTo(2);
        assertThat(s.overall().hiddenSmallAreas()).isEqualTo(1); // Đông Bắc chỉ 4 khách
        assertThat(s.overall().eligible()).isEqualTo(6);
        assertThat(s.overall().awaitingApproval()).isEqualTo(17); // 23 trừ 6 đã duyệt

        assertThat(s.areas()).hasSize(1);
        AdvisorSnapshot.Area a = s.areas().getFirst();
        assertThat(a.code()).isEqualTo("S:DONG_NAM_BO");
        assertThat(a.label()).isEqualTo("Đông Nam Bộ");
        assertThat(a.region()).isEqualTo("Miền Nam");
        assertThat(a.customers()).isEqualTo(17);
        assertThat(a.eligible()).isEqualTo(6);
        assertThat(a.awaitingApproval()).isEqualTo(11);
        assertThat(a.newLast30Days()).isEqualTo(17);
        assertThat(a.recency()).isEqualTo(new AdvisorSnapshot.Recency(8, 3, 3, 2, 1));
        // chỉ tỉnh đủ 10 khách mới được liệt kê riêng
        assertThat(a.topProvinces()).extracting(AdvisorSnapshot.ProvinceInfo::code).containsExactly("tphcm");
        assertThat(a.weather()).isNull(); // chưa có dự báo thì không bịa
    }

    @Test
    void phayLoiMoiVaKhungGioGui() {
        long campaign = invites.createCampaign("Thử", "Chào {ten}", 14, 3);
        List<Long> ids = jdbc.sql("SELECT id FROM invitation WHERE campaign_id = :c ORDER BY id").param("c", campaign)
                .query(Long.class).list();
        assertThat(ids).hasSize(3);
        String[] hours = {"09:30", "15:10", "22:00"}; // giờ Việt Nam
        for (int i = 0; i < 3; i++) {
            jdbc.sql("""
                    UPDATE invitation SET status = CASE WHEN :i = 0 THEN 'JOINED' WHEN :i = 1 THEN 'FRIENDED' ELSE 'SENT' END,
                        sent_at = (date '2026-11-20' + CAST(:t AS time)) AT TIME ZONE 'Asia/Ho_Chi_Minh',
                        friended_at = CASE WHEN :i < 2 THEN now() END, joined_at = CASE WHEN :i = 0 THEN now() END
                    WHERE id = :id""").param("t", hours[i]).param("i", i).param("id", ids.get(i)).update();
        }
        long invitedCustomer = jdbc.sql("SELECT customer_id FROM invitation WHERE id = :id").param("id", ids.get(2))
                .query(Long.class).single();
        contacts.suppressAs(invitedCustomer, "thử", "test");

        AdvisorSnapshot s = service.build();
        assertThat(s.overall().funnel()).isEqualTo(new AdvisorSnapshot.Funnel(3, 2, 1, 1));
        assertThat(s.overall().eligible()).isEqualTo(3); // 6 đã duyệt trừ 3 đã mời
        AdvisorSnapshot.Area a = s.areas().getFirst();
        assertThat(a.funnel()).isEqualTo(new AdvisorSnapshot.Funnel(3, 2, 1, 1));
        assertThat(s.sendSlots()).extracting(AdvisorSnapshot.Slot::label, AdvisorSnapshot.Slot::sent, AdvisorSnapshot.Slot::friended)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("08-11", 1L, 1L),
                        org.assertj.core.groups.Tuple.tuple("11-14", 0L, 0L),
                        org.assertj.core.groups.Tuple.tuple("14-17", 1L, 1L),
                        org.assertj.core.groups.Tuple.tuple("17-20", 0L, 0L),
                        org.assertj.core.groups.Tuple.tuple("khac", 1L, 0L));
    }

    @Test
    void thoiTietTrungBinhTheoSoKhachCuaTungTinh() {
        forecast("tphcm", 24.0, 34.0, 6.0);      // 12 khách, mưa 6 mm
        forecast("binh-duong", 26.0, 36.0, 0.0); // 5 khách, không mưa
        AdvisorSnapshot.Weather w = service.build().areas().getFirst().weather();
        assertThat(w).isNotNull();
        assertThat(w.avgMinTemp()).isEqualTo(24.6);
        assertThat(w.avgMaxTemp()).isEqualTo(34.6);
        assertThat(w.rainyPercent()).isEqualTo(71); // 12/17 khách ở tỉnh có mưa đáng kể
        assertThat(w.coveragePercent()).isEqualTo(100);
        assertThat(service.build().areas().getFirst().topProvinces().getFirst().minTemp()).isEqualTo(24);
    }

    @Test
    void duBaoNhieuNgayTrungBinhTheoSoKhach() {
        java.time.LocalDate today = java.time.LocalDate.now(AdvisorSnapshotService.ZONE);
        // TP.HCM (12 khách): hôm nay 24-34, mưa 12 mm; ngày mai 25-35, không mưa. Bình Dương (5 khách): chỉ có hôm nay 26-36, mưa 2 mm.
        String hcmDaily = "[[\"" + today + "\",24.0,34.0,12.0],[\"" + today.plusDays(1) + "\",25.0,35.0,0.0]]";
        String bdDaily = "[[\"" + today + "\",26.0,36.0,2.0]]";
        jdbc.sql("""
                INSERT INTO weather_forecast (province, min_temp, max_temp, symbol, hourly, daily, expires_at)
                VALUES ('tphcm', 24, 34, 'cloudy', '[]'::jsonb, CAST(:d AS jsonb), now() + interval '3 hours'),
                       ('binh-duong', 26, 36, 'cloudy', '[]'::jsonb, CAST(:b AS jsonb), now() + interval '3 hours')""")
                .param("d", hcmDaily).param("b", bdDaily).update();
        var w = service.build().areas().getFirst().weather();
        assertThat(w.outlook()).hasSize(2);
        assertThat(w.coverageDays()).isEqualTo(2);
        var d0 = w.outlook().get(0);
        assertThat(d0.inDays()).isZero();
        assertThat(d0.avgMinTemp()).isEqualTo(24.6);   // (12*24 + 5*26) / 17
        assertThat(d0.avgMaxTemp()).isEqualTo(34.6);
        assertThat(d0.rainyPercent()).isEqualTo(71);    // 12/17 khách ở tỉnh có ngày mưa từ 10 mm
        var d1 = w.outlook().get(1);
        assertThat(d1.avgMinTemp()).isEqualTo(25.0);    // chỉ TP.HCM có dự báo ngày mai
        assertThat(d1.rainyPercent()).isZero();
    }

    @Test
    void duBaoNhieuNgayCoDoAmThiTinhNhietDoCamNhanVaNhanHopMacAo() {
        java.time.LocalDate today = java.time.LocalDate.now(AdvisorSnapshotService.ZONE);
        // TP.HCM (12 khách): hôm nay 34°C ẩm 70%, mây 20%, mưa ít; ngày mai 30°C ẩm 95%. Bình Dương (5 khách): hôm nay 36°C ẩm 60%, mây 40%, và không có độ ẩm ngày mai.
        String hcmDaily = "[[\"" + today + "\",24.0,34.0,1.0,70,20],[\"" + today.plusDays(1) + "\",25.0,30.0,0.0,95,60]]";
        String bdDaily = "[[\"" + today + "\",26.0,36.0,2.0,60,40],[\"" + today.plusDays(1) + "\",26.0,31.0,0.0]]";
        jdbc.sql("""
                INSERT INTO weather_forecast (province, min_temp, max_temp, symbol, hourly, daily, expires_at)
                VALUES ('tphcm', 24, 34, 'cloudy', '[]'::jsonb, CAST(:d AS jsonb), now() + interval '3 hours'),
                       ('binh-duong', 26, 36, 'cloudy', '[]'::jsonb, CAST(:b AS jsonb), now() + interval '3 hours')""")
                .param("d", hcmDaily).param("b", bdDaily).update();
        var snap = service.build();
        var outlook = snap.areas().getFirst().weather().outlook();
        var d0 = outlook.get(0);
        assertThat(d0.avgHumidity()).isEqualTo(67);     // (12*70 + 5*60) / 17
        assertThat(d0.avgCloud()).isEqualTo(26);        // (12*20 + 5*40) / 17
        assertThat(d0.avgFeels()).isBetween(40.0, 52.0); // 34°C ẩm 70% và 36°C ẩm 60% đều nóng bức rất cao
        assertThat(d0.fit()).isEqualTo("RAT_HOP");
        var d1 = outlook.get(1);
        assertThat(d1.avgHumidity()).isEqualTo(95);     // chỉ TP.HCM có độ ẩm ngày mai
        assertThat(d1.fit()).isEqualTo("HOP");          // 30°C ẩm 95% rất bức nhưng ẩm quá nên hạ một bậc
        // ngưỡng đưa cho AI có trong giới hạn
        assertThat(snap.limits().heat()).isEqualTo(HeatFit.Config.DEFAULT);
        assertThat(snap.toJson()).contains("\"avg_feels\"").contains("\"avg_humidity\"").contains("\"fit\":\"RAT_HOP\"").contains("\"very_feels\":35");
    }

    @Test
    void ketQuaTheoBuocChiHienKhiDuKhachVaCoKetQuaDeXuatTruoc() {
        long campaign = invites.createCampaign("Đợt đã gửi", null, 14, 6, "P:tphcm");
        List<Long> inv = jdbc.sql("SELECT id FROM invitation WHERE campaign_id = :c ORDER BY id").param("c", campaign).query(Long.class).list();
        // mới nhắn 3 khách: chưa đủ để kết luận
        for (int i = 0; i < 3; i++) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE id = :id").param("id", inv.get(i)).update();
        }
        var small = service.build().campaigns().getFirst();
        assertThat(small.sent()).isEqualTo(3);
        assertThat(small.friended()).isNull();
        assertThat(small.joined()).isNull();
        assertThat(small.optedOut()).isNull();
        // nhắn đủ 6, 2 kết bạn, 1 vào nhóm, 1 đã từ chối
        for (int i = 0; i < 6; i++) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE id = :id").param("id", inv.get(i)).update();
        }
        jdbc.sql("UPDATE invitation SET friended_at = now() WHERE id IN (:ids)").param("ids", inv.subList(0, 2)).update();
        jdbc.sql("UPDATE invitation SET joined_at = now() WHERE id = :id").param("id", inv.get(0)).update();
        String phone = jdbc.sql("SELECT c.phone FROM invitation i JOIN customer c ON c.id = i.customer_id WHERE i.id = :id")
                .param("id", inv.get(5)).query(String.class).single();
        jdbc.sql("""
                INSERT INTO suppression (phone_hash, reason, source, recorded_by) VALUES (encode(sha256(convert_to(:p, 'UTF8')), 'hex'), 'OPT_OUT', 'test', 'test')""")
                .param("p", phone).update();
        // một đề xuất AI đã triển khai thành chiến dịch này
        long run = jdbc.sql("INSERT INTO advisor_run (created_by, status, snapshot_json) VALUES ('admin', 'OK', '{}') RETURNING id").query(Long.class).single();
        jdbc.sql("""
                INSERT INTO campaign_proposal (run_id, title, area, batch_size, start_on, end_on, window_from, window_to, daily_cap, reasons,
                    confidence, state, decided_by, decided_at, campaign_id)
                VALUES (:r, 'Đề xuất cũ', 'P:tphcm', 6, CURRENT_DATE, CURRENT_DATE + 3, '09:00', '11:00', 10, '["x"]'::jsonb, 0.55,
                    'APPROVED', 'admin', now() - interval '2 days', :c)""").param("r", run).param("c", campaign).update();

        AdvisorSnapshot s = service.build();
        var c = s.campaigns().getFirst();
        assertThat(c.sent()).isEqualTo(6);
        assertThat(c.friended()).isEqualTo(2L);
        assertThat(c.joined()).isEqualTo(1L);
        assertThat(c.optedOut()).isEqualTo(1L);
        assertThat(s.pastProposals()).hasSize(1);
        var past = s.pastProposals().getFirst();
        assertThat(past.confidence()).isEqualTo(0.55);
        assertThat(past.daysAgo()).isEqualTo(2);
        assertThat(past.sent()).isEqualTo(6);
        assertThat(past.friended()).isEqualTo(2);
        assertThat(past.optedOut()).isEqualTo(1);
        assertThat(s.toJson()).doesNotContain("Đề xuất cũ").doesNotContain("Đợt đã gửi").doesNotContain(phone);
    }

    @Test
    void jsonGuiChoAiKhongCoDuLieuCaNhan() {
        forecast("tphcm", 24.0, 34.0, 6.0);
        invites.createCampaign("Thử", "Chào {ten}", 14, 2);
        String json = service.build().toJson();

        assertThat(json).contains("\"S:DONG_NAM_BO\"");
        assertThat(json).contains("\"awaiting_approval\"", "\"send_slots\"", "\"max_campaign_size\"");
        // không tên, địa chỉ, số điện thoại (đủ dạng), mã khách, email, đường dẫn
        assertThat(json).doesNotContain("BiMat", "Nguyen", "Duong", "+84", "0900000", "@", "http", "Chào {ten}", "Thử");
        assertThat(json).doesNotContainPattern("\\d{8,}");
        assertThat(json).doesNotContainPattern("\\d{3}[ .-]?\\d{3}[ .-]?\\d{3,4}");
    }

    @Test
    void baoChoAiCacChienDichDangChoMaKhongCoTenHayKhach() {
        long id = invites.createCampaign("Chiến dịch BiMat ten rieng", null, 14, 3, "P:tphcm");
        jdbc.sql("UPDATE invitation_campaign SET start_on = CURRENT_DATE, end_on = CURRENT_DATE + 5, daily_cap = 7 WHERE id = :id").param("id", id).update();

        AdvisorSnapshot s = service.build();
        assertThat(s.campaigns()).hasSize(1);
        var c = s.campaigns().getFirst();
        assertThat(c.scope()).isEqualTo("P:tphcm");
        assertThat(c.state()).isEqualTo("CHUA_DUYET");
        assertThat(c.open()).isTrue();
        assertThat(c.total()).isEqualTo(3);
        assertThat(c.ready()).isEqualTo(3);
        assertThat(c.sent()).isZero();
        assertThat(c.dailyCap()).isEqualTo(7);
        assertThat(s.toJson()).doesNotContain("BiMat").doesNotContain("Chiến dịch");

        jdbc.sql("UPDATE invitation_campaign SET auto_send_approved_at = now() WHERE id = :id").param("id", id).update();
        assertThat(service.build().campaigns().getFirst().state()).isEqualTo("DANG_GUI");
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE campaign_id = :id").param("id", id).update();
        var done = service.build().campaigns().getFirst();
        assertThat(done.state()).isEqualTo("XONG");
        assertThat(done.sent()).isEqualTo(3);
    }

    private void approveProvince(String province) {
        jdbc.sql("SELECT id FROM customer WHERE province = :p").param("p", province).query(Long.class).list().forEach(contacts::approve);
    }

    @Test
    void chienDichLuuTruNgayKetThucCuHayBoDoKhongLamDoiTrangThai() {
        approveProvince("binh-duong");
        approveProvince("ha-giang");
        long a = invites.createCampaign("Cũ đã lưu trữ", null, 14, 3, "P:tphcm");
        long b = invites.createCampaign("Có ngày kết thúc cũ", null, 14, 3, "P:binh-duong");
        long c = invites.createCampaign("Cũ bỏ dở", null, 14, 2, "P:ha-giang");
        jdbc.sql("UPDATE invitation_campaign SET archived_at = now() WHERE id = :id").param("id", a).update();
        jdbc.sql("UPDATE invitation_campaign SET auto_send_approved_at = now(), start_on = CURRENT_DATE - 20, end_on = CURRENT_DATE - 3 WHERE id = :id")
                .param("id", b).update();
        jdbc.sql("UPDATE invitation_campaign SET created_at = now() - interval '45 days' WHERE id = :id").param("id", c).update();

        var byScope = new java.util.HashMap<String, AdvisorSnapshot.CampaignInfo>();
        service.build().campaigns().forEach(i -> byScope.put(i.scope(), i));
        // lưu trữ mà chưa đủ khách đã nhắn thì không đưa cho AI (không có gì để học)
        assertThat(byScope).doesNotContainKey("P:tphcm");
        // 30/11/2026: ngày kết thúc cũ không còn ý nghĩa; còn khách chờ và đã duyệt thì vẫn đang chạy
        assertThat(byScope.get("P:binh-duong").state()).isEqualTo("DANG_GUI");
        assertThat(byScope.get("P:binh-duong").open()).isTrue();
        assertThat(byScope.get("P:ha-giang").state()).isEqualTo("BO_DO");
        assertThat(byScope.get("P:ha-giang").open()).isFalse();
    }

    @Test
    void chienDichLuuTruCoDuKetQuaVanDuocBaoChoAiNhungKhongChanDeXuat() {
        long id = invites.createCampaign("Đã lưu trữ có kết quả", null, 14, 6, "P:tphcm");
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE campaign_id = :id").param("id", id).update();
        jdbc.sql("UPDATE invitation_campaign SET archived_at = now(), start_on = CURRENT_DATE, end_on = CURRENT_DATE + 5 WHERE id = :id")
                .param("id", id).update();
        var c = service.build().campaigns().getFirst();
        assertThat(c.state()).isEqualTo("LUU_TRU");
        assertThat(c.open()).isFalse();
        assertThat(c.sent()).isEqualTo(6);
        assertThat(c.friended()).isNotNull();
    }

    @Test
    void chienDichConChayXepTruocChienDichLuuTru() {
        approveProvince("binh-duong");
        long old = invites.createCampaign("Cũ", null, 14, 6, "P:tphcm");
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE campaign_id = :id").param("id", old).update();
        jdbc.sql("UPDATE invitation_campaign SET archived_at = now() WHERE id = :id").param("id", old).update();
        long open = invites.createCampaign("Mới", null, 14, 2, "P:binh-duong");
        var list = service.build().campaigns();
        assertThat(list).hasSize(2);
        assertThat(list.getFirst().scope()).isEqualTo("P:binh-duong");
        assertThat(list.getFirst().open()).isTrue();
        assertThat(open).isGreaterThan(old);
    }

    private long batchId;

    /** Một đơn giao thành công của số điện thoại này, với tên hàng cho trước. */
    private void delivered(String phone, String goods, String tracking) {
        if (batchId == 0) {
            batchId = jdbc.sql("INSERT INTO import_batch (carrier, filename, sha256, file_content) VALUES ('JT_EXPRESS', 'f.csv', 'x', '\\x00') RETURNING id")
                    .query(Long.class).single();
        }
        jdbc.sql("""
                INSERT INTO shipment (carrier, tracking_no, receiver_phone_raw, receiver_phone, created_on, raw_status, status_key,
                                      canonical_status, goods, raw_payload, first_batch_id, last_batch_id)
                VALUES ('JT_EXPRESS', :t, :p, :p, now(), 'x', 'x', 'DELIVERED', :g, '{}'::jsonb, :b, :b)""")
                .param("t", tracking).param("p", phone).param("g", goods, java.sql.Types.VARCHAR).param("b", batchId).update();
    }

    @Test
    void demKhachDuDieuKienTheoNhomHangDaMua() {
        List<String> phones = jdbc.sql("SELECT phone FROM customer WHERE id IN (:ids) ORDER BY id").param("ids", hcm.subList(0, 6))
                .query(String.class).list();
        delivered(phones.get(0), "Áo điều hòa kèm pin 20000mAh", "T1");
        delivered(phones.get(1), "Áo điều hòa nam", "T2");
        delivered(phones.get(1), "Áo điều hòa nam", "T3"); // cùng nhóm, vẫn đếm một khách
        delivered(phones.get(2), "Dây sạc type C", "T4");
        delivered(phones.get(3), null, "T5");

        var a = service.build().areas().getFirst();
        assertThat(a.products()).isEqualTo(new AdvisorSnapshot.Products(2, 1, 1, 1));
        assertThat(service.build().toJson()).doesNotContain("Dây sạc").doesNotContain("20000mAh").contains("\"ao_dieu_hoa\":2");
    }
}
