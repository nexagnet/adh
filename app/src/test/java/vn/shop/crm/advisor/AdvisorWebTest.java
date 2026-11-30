package vn.shop.crm.advisor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ContactService;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Trang "Đề xuất của AI": cần đăng nhập; duyệt chỉ tạo chiến dịch CHƯA duyệt tự gửi (không tin nào đi), số khách không vượt số còn đủ điều kiện,
 * chữ của AI không vào mẫu tin gửi khách, bấm hai lần không tạo hai chiến dịch, đề xuất quá hạn không duyệt được.
 */
class AdvisorWebTest extends AbstractPostgresTest {

    static final String ANGLE = "Nhan manh troi ret hom nay";

    @Autowired WebApplicationContext context;
    @Autowired ContactService contacts;
    @Autowired Clock clock;
    MockMvc mvc;
    long runId;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ids.add(jdbc.sql("""
                    INSERT INTO customer (phone, name, address, segment, successful_purchases, province, last_order_on)
                    VALUES (:p, :n, :a, 'ONE_TIME', 1, 'tphcm', now() - interval '20 days') RETURNING id""")
                    .param("p", String.format("+84900002%03d", i)).param("n", "Khach " + i).param("a", "So " + i + " Duong Thu")
                    .query(Long.class).single());
        }
        for (int i = 0; i < 8; i++) {
            contacts.approve(ids.get(i)); // 8 khách đủ điều kiện ở miền Nam
        }
        runId = jdbc.sql("""
                INSERT INTO advisor_run (created_by, status, snapshot_json, ai_output)
                VALUES ('admin', 'OK', '{"generated_on":"2026-11-23","overall":{"customers":10}}', '{"proposals":[]}') RETURNING id""")
                .query(Long.class).single();
    }

    private LocalDate today() {
        return clock.instant().atZone(AdvisorSnapshotService.ZONE).toLocalDate();
    }

    private long proposal(String title, String area, int batch, LocalDate start) {
        return jdbc.sql("""
                INSERT INTO campaign_proposal (run_id, title, area, batch_size, start_on, end_on, window_from, window_to, daily_cap,
                    message_angle, reasons, risks, confidence, confidence_capped)
                VALUES (:run, :title, :area, :batch, :start, :end, '09:00', '11:00', 10, :angle,
                    '["Dự báo lạnh ở miền Nam"]'::jsonb, '["Chưa có lịch sử phản hồi"]'::jsonb, 0.55, TRUE) RETURNING id""")
                .param("run", runId).param("title", title).param("area", area).param("batch", batch)
                .param("start", start).param("end", start.plusDays(5)).param("angle", ANGLE).query(Long.class).single();
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    private String state(long id) {
        return jdbc.sql("SELECT state FROM campaign_proposal WHERE id = :id").param("id", id).query(String.class).single();
    }

    @Test
    void canDangNhap() throws Exception {
        long id = proposal("Đợt 1", "R:NAM", 5, today());
        mvc.perform(get("/advisor")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/advisor/runs/" + runId)).andExpect(status().is3xxRedirection());
        mvc.perform(post("/advisor/run").with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(csrf())).andExpect(status().is3xxRedirection());
        assertThat(count("invitation_campaign")).isZero();
        assertThat(state(id)).isEqualTo("PROPOSED");
    }

    @Test
    void trangHienLyDoRuiRoDoTinCayVaNutTatKhiTinhNangTat() throws Exception {
        proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        mvc.perform(get("/advisor").with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Rét đợt 1, miền Nam")))
                .andExpect(content().string(containsString("Dự báo lạnh ở miền Nam")))
                .andExpect(content().string(containsString("Chưa có lịch sử phản hồi")))
                .andExpect(content().string(containsString("Tạo chiến dịch chờ duyệt (chưa gửi gì)")))
                .andExpect(content().string(not(containsString(">Triển khai<"))))
                .andExpect(content().string(containsString("Tính năng đang tắt")))
                .andExpect(content().string(not(containsString("Nhờ AI đề xuất</button>"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void theHienSoKhachKhopThatVaPhieuThuHepTuTungDieuKien() throws Exception {
        proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        // đề xuất thứ hai có bộ lọc loại hết khách (lần mua gần nhất cách đây không quá 5 ngày, trong khi khách mua cách đây 20 ngày)
        long strict = proposal("Đợt lọc chặt", "R:NAM", 5, today().plusDays(1));
        jdbc.sql("UPDATE campaign_proposal SET filter_json = CAST(:f AS jsonb) WHERE id = :id")
                .param("f", vn.shop.crm.contact.CustomerFilter.builder().days(null, 5).build().toJson()).param("id", strict).update();
        String html = mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("khách đang khớp đề xuất này")))
                .andExpect(content().string(containsString("Đủ điều kiện mời, chưa từng được mời")))
                .andExpect(content().string(containsString("Lần mua gần nhất cách đây không quá 5 ngày")))
                .andExpect(content().string(containsString("hiện chưa còn khách nào")))
                .andExpect(content().string(containsString("Chỉ đếm lúc mở trang")))
                .andExpect(content().string(not(containsString("+84900002"))))
                .andExpect(content().string(not(containsString("Khach 1"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("<strong class=\"reach-n\">8</strong>");
        assertThat(count("invitation_campaign")).as("chỉ đếm, không tạo chiến dịch").isZero();
        assertThat(count("invitation")).isZero();
    }

    @Test
    void theBaoKhiSoKhachKhopItHonLoDeXuat() throws Exception {
        proposal("Lô lớn", "R:NAM", 20, today());
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("AI đề xuất 20 khách nhưng bây giờ chỉ còn 8 khách khớp")))
                .andExpect(content().string(containsString("tạo chiến dịch sẽ nhắn")));
    }

    @Test
    void theHienNhipGuiTinSeGuiVaMucChacDoMaTinh() throws Exception {
        long id = proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        jdbc.sql("UPDATE campaign_proposal SET confidence_capped = FALSE WHERE id = :id").param("id", id).update();
        String html = mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Nhịp gửi")))
                .andExpect(content().string(containsString("10 khách mỗi ngày")))
                .andExpect(content().string(containsString("gửi xong sau 1 ngày gửi")))
                .andExpect(content().string(containsString("Tin sẽ gửi (Tin 1 mặc định)")))
                .andExpect(content().string(containsString("Dạ em chào bác Lan")))
                .andExpect(content().string(containsString("Mức chắc:")))
                .andExpect(content().string(containsString("Thử lần đầu")))
                .andExpect(content().string(containsString("không phải AI tự chấm")))
                .andExpect(content().string(not(containsString("AI tự chấm độ tin cậy"))))
                .andExpect(content().string(not(containsString("Exception"))))
                .andReturn().getResponse().getContentAsString();
        // "Vì sao bây giờ" nằm ở đầu thẻ, trước số liệu và nhịp gửi; thẻ đầu mở sẵn
        assertThat(html.indexOf("Vì sao bây giờ")).isPositive().isLessThan(html.indexOf("Nhịp gửi"));
        assertThat(html).contains("<details class=\"card-fold\" open=\"open\">");
        assertThat(html).contains("Sửa tin trong form tạo chiến dịch");
        assertThat(html).doesNotContain("{ten}", "{cua_hang}", "{mien}");
        assertThat(count("invitation_campaign")).isZero();
    }

    @Test
    void mucChacTheoSoKhachThatDaNhanTrongKhuVucVaKhongTinhSoThu() throws Exception {
        long id = proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        jdbc.sql("UPDATE campaign_proposal SET confidence_capped = FALSE WHERE id = :id").param("id", id).update();
        // 5 khách THẬT đã nhắn Tin 1 ở miền Nam (tphcm): đủ so sánh nhưng dưới 20 nên "Cần để ý"
        long campaign = jdbc.sql("INSERT INTO invitation_campaign (name, message_template, expires_days, created_by) VALUES ('c', 't', 14, 'admin') RETURNING id")
                .query(Long.class).single();
        var ids = jdbc.sql("SELECT id FROM customer ORDER BY id LIMIT 5").query(Long.class).list();
        assertThat(ids).hasSize(5);
        assertThat(proposalsSent()).isZero();
        for (Long cid : ids) {
            jdbc.sql("INSERT INTO invitation (campaign_id, customer_id, token, status, expires_at, sent_at) VALUES (:k, :c, :t, 'SENT', now() + interval '10 days', now())")
                    .param("c", cid).param("k", campaign).param("t", "tok" + cid).update();
        }
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Cần để ý")))
                .andExpect(content().string(containsString("Khu vực này mới nhắn 5 khách (dưới 20)")));
    }

    @Test
    void theSoVoiCacLanTruocHienPhuBatKhiDuSoLieuVaBaoChuaDuKhiIt() throws Exception {
        proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("So với các lần trước")))
                .andExpect(content().string(containsString("Khu vực này mới nhắn 0 khách (dưới 5)")))
                .andExpect(content().string(containsString("Chưa đủ số liệu")));
        long campaign = jdbc.sql("INSERT INTO invitation_campaign (name, message_template, expires_days, created_by) VALUES ('c', 't', 14, 'admin') RETURNING id")
                .query(Long.class).single();
        var ids = jdbc.sql("SELECT id FROM customer ORDER BY id LIMIT 5").query(Long.class).list();
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("""
                    INSERT INTO invitation (campaign_id, customer_id, token, status, expires_at, sent_at, friended_at, joined_at)
                    VALUES (:k, :c, :t, 'SENT', now() + interval '10 days', now(),
                            CASE WHEN :i < 2 THEN now() END, CASE WHEN :i < 1 THEN now() END)""")
                    .param("c", ids.get(i)).param("k", campaign).param("t", "tok" + ids.get(i)).param("i", i).update();
        }
        String html = mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("So với các lần trước")))
                .andExpect(content().string(containsString("2 (40%)")))
                .andExpect(content().string(containsString("1 (20%)")))
                .andExpect(content().string(containsString("0 (0%)")))
                .andExpect(content().string(containsString("Mọi chiến dịch, mọi khu vực")))
                .andExpect(content().string(not(containsString("Exception"))))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).doesNotContain("Khu vực này mới nhắn 5 khách (dưới 5)");
    }

    @Test
    void nhipGuiHienHanMucThatKhiDeXuatCaoHonTranHeThong() throws Exception {
        long id = proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        jdbc.sql("UPDATE campaign_proposal SET daily_cap = 40 WHERE id = :id").param("id", id).update();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("AI đề xuất 40, hệ thống hạ xuống vì trần chung")));
        // đề xuất thấp hơn trần thì không có ghi chú
        jdbc.sql("UPDATE campaign_proposal SET daily_cap = 5 WHERE id = :id").param("id", id).update();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("5 khách mỗi ngày")))
                .andExpect(content().string(not(containsString("hệ thống hạ xuống"))));
    }

    @Test
    void theHienBanDoNhoVaBangSoKhachTheoTinh() throws Exception {
        proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        String name = vn.shop.crm.geo.VnGeo.byCode("tphcm").orElseThrow().name();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách khớp nằm ở đâu")))
                .andExpect(content().string(containsString("class=\"mini-map\"")))
                .andExpect(content().string(containsString("&quot;tphcm&quot;")))
                .andExpect(content().string(containsString("/map/vn-provinces.geojson")))
                .andExpect(content().string(containsString("mini-map.js")))
                .andExpect(content().string(containsString(name)))
                .andExpect(content().string(not(containsString("Exception"))));
        // không còn khách khớp thì không vẽ bản đồ
        jdbc.sql("DELETE FROM contact_basis").update();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Khách khớp nằm ở đâu"))));
    }

    @Test
    void theHienDongThoiTietTheoDiemHopMacDaLuuVaChuaRoThiGhiRo() throws Exception {
        long id = proposal("Nóng đợt 1, miền Nam", "R:NAM", 5, today());
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Chưa rõ thời tiết")))
                .andExpect(content().string(not(containsString("Rất hợp"))));
        jdbc.sql("UPDATE campaign_proposal SET heat_fit = 'RAT_HOP', heat_note = 'Rất hợp: nóng cảm nhận khoảng 38°C, độ ẩm khoảng 62%, ít mưa.' WHERE id = :id")
                .param("id", id).update();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Rất hợp")))
                .andExpect(content().string(containsString("nóng cảm nhận khoảng 38°C")));
        jdbc.sql("UPDATE campaign_proposal SET heat_fit = 'CHUA_HOP', heat_note = 'Chưa hợp: nóng cảm nhận khoảng 24°C, cần từ 31°C.' WHERE id = :id")
                .param("id", id).update();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Chưa hợp")));
    }

    @Test
    void theCoNutSuaTrongFormVaFormDuocDienSanTuDeXuat() throws Exception {
        long id = proposal("Nóng đợt 1, miền Nam", "R:NAM", 5, today());
        jdbc.sql("UPDATE campaign_proposal SET filter_json = CAST(:f AS jsonb), product_group = 'PIN' WHERE id = :id")
                .param("f", vn.shop.crm.contact.CustomerFilter.builder().cancelled(vn.shop.crm.contact.CustomerFilter.Tri.NO).build().toJson())
                .param("id", id).update();
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Sửa trong form")))
                .andExpect(content().string(containsString("/campaigns?tab=moi&amp;proposal=" + id)));
        String html = mvc.perform(get("/campaigns").param("tab", "moi").param("proposal", String.valueOf(id)).with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Đang sửa đề xuất của AI")))
                .andExpect(content().string(containsString("name=\"proposalId\"")))
                .andExpect(content().string(containsString("value=\"" + id + "\"")))
                .andExpect(content().string(containsString("value=\"Nóng đợt 1, miền Nam\"")))
                .andExpect(content().string(containsString("id=\"prefill-values\"")))
                .andExpect(content().string(containsString("&quot;cancelled&quot;:&quot;NO&quot;")))
                .andExpect(content().string(containsString("&quot;bought&quot;:[&quot;PIN&quot;]")))
                .andExpect(content().string(containsString("tối đa 10 khách mỗi ngày")))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).containsPattern("<option value=\"R:NAM\"[^>]*selected");
        assertThat(html).containsPattern("name=\"count\"[^>]*value=\"5\"");
        // đề xuất không còn chờ thì form để trống và báo rõ
        jdbc.sql("UPDATE campaign_proposal SET state = 'REJECTED' WHERE id = :id").param("id", id).update();
        mvc.perform(get("/campaigns").param("tab", "moi").param("proposal", String.valueOf(id)).with(user("admin")))
                .andExpect(content().string(containsString("không còn chờ quyết định")))
                .andExpect(content().string(not(containsString("name=\"proposalId\""))));
    }

    @Test
    void taoTuFormSuaDuocDatLichCuaDeXuatVaDanhDauDaDuyet() throws Exception {
        long id = proposal("Nóng đợt 1, miền Nam", "R:NAM", 5, today());
        mvc.perform(post("/campaigns").with(user("admin")).with(csrf())
                        .param("name", "Nóng đợt 1, đã sửa").param("count", "3").param("expiresDays", "20").param("area", "R:NAM")
                        .param("proposalId", String.valueOf(id)))
                .andExpect(redirectedUrlPattern("/campaigns/*"));
        long campaign = jdbc.sql("SELECT campaign_id FROM campaign_proposal WHERE id = :id").param("id", id).query(Long.class).single();
        assertThat(state(id)).isEqualTo("APPROVED");
        assertThat(jdbc.sql("SELECT name FROM invitation_campaign WHERE id = :c").param("c", campaign).query(String.class).single())
                .isEqualTo("Nóng đợt 1, đã sửa");
        assertThat(jdbc.sql("SELECT expires_days FROM invitation_campaign WHERE id = :c").param("c", campaign).query(Integer.class).single()).isEqualTo(20);
        assertThat(jdbc.sql("SELECT count(*) FROM invitation WHERE campaign_id = :c").param("c", campaign).query(Long.class).single()).isEqualTo(3);
        // lịch của đề xuất được đặt vào chiến dịch (khung giờ AI đề xuất 09:00 đến 11:00)
        assertThat(jdbc.sql("SELECT window_from::text FROM invitation_campaign WHERE id = :c").param("c", campaign).query(String.class).single())
                .startsWith("09:00");
        // bấm tạo lần hai với cùng đề xuất thì bị từ chối, không tạo thêm chiến dịch
        long before = count("invitation_campaign");
        try {
            mvc.perform(post("/campaigns").with(user("admin")).with(csrf())
                    .param("name", "Lần hai").param("count", "3").param("proposalId", String.valueOf(id)));
        } catch (Exception ignored) {
            // lỗi nghiệp vụ được ném ra cho bộ xử lý lỗi chung
        }
        assertThat(count("invitation_campaign")).isEqualTo(before);
    }

    @Test
    void manhTomTatDungChungOXemTruocVaChiTietChienDich() throws Exception {
        mvc.perform(post("/campaigns/preview").with(user("admin")).with(csrf()).param("area", "R:NAM").param("count", "5"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"reach-funnel\"")))
                .andExpect(content().string(containsString("class=\"mini-map\"")))
                .andExpect(content().string(containsString("&quot;tphcm&quot;")));
        long campaign = invitesCampaign();
        mvc.perform(get("/campaigns/" + campaign).with(user("admin"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách còn khớp bộ lọc, chưa từng được mời")))
                .andExpect(content().string(containsString("class=\"reach-funnel\"")));
    }

    private long invitesCampaign() {
        return jdbc.sql("INSERT INTO invitation_campaign (name, message_template, expires_days, created_by, geo_scope) VALUES ('c', 't', 14, 'admin', 'R:NAM') RETURNING id")
                .query(Long.class).single();
    }

    private long proposalsSent() {
        return jdbc.sql("SELECT count(*) FROM invitation WHERE sent_at IS NOT NULL").query(Long.class).single();
    }

    @Test
    void bamNhoAiKhiTatThiBaoLoiVaKhongGoiGi() throws Exception {
        mvc.perform(post("/advisor/run").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrl("/advisor"))
                .andExpect(flash().attribute("flashBad", containsString("đang tắt")));
        assertThat(count("advisor_run")).isEqualTo(1); // chỉ lượt dựng sẵn của test, không thêm lượt nào
    }

    @Test
    void trangVaTrangThaiTheoDoiLuotDangChayRoiBaoLoiHetGio() throws Exception {
        long id = jdbc.sql("""
                INSERT INTO advisor_run (status, created_by, snapshot_json)
                VALUES ('RUNNING', 'admin', '{}') RETURNING id
                """).query(Long.class).single();
        mvc.perform(get("/advisor").param("job", Long.toString(id)).with(user("admin")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("AI đang xử lý")));
        mvc.perform(get("/advisor/status/" + id).with(user("admin")))
                .andExpect(status().isOk()).andExpect(content().json("{\"running\":true}"));
        // Lượt suy nghĩ sâu được chờ AI tới 300 giây (trần 360): 7 phút vẫn là đang chạy, 11 phút mới quá hạn.
        jdbc.sql("UPDATE advisor_run SET created_at = now() - interval '7 minutes' WHERE id = :id").param("id", id).update();
        mvc.perform(get("/advisor/status/" + id).with(user("admin")))
                .andExpect(status().isOk()).andExpect(content().json("{\"running\":true}"));
        jdbc.sql("UPDATE advisor_run SET created_at = now() - interval '11 minutes' WHERE id = :id").param("id", id).update();
        mvc.perform(get("/advisor/status/" + id).with(user("admin")))
                .andExpect(status().isOk()).andExpect(content().json("{\"running\":false}"));
        mvc.perform(get("/advisor").param("job", Long.toString(id)).with(user("admin")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("quá thời gian xử lý")));
    }

    @Test
    void duyetDatHanLoiMoiToiSauNgayKetThucVaBatHoanKhiMua() throws Exception {
        long id = proposal("Đợt xa", "R:NAM", 5, today().plusDays(25));
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrlPattern("/campaigns/*"));
        long days = jdbc.sql("SELECT expires_days FROM invitation_campaign").query(Long.class).single();
        assertThat(days).as("hạn lời mời phải tới sau ngày kết thúc (25 + 5 ngày) cộng 14 ngày, không phải 14 ngày từ lúc tạo").isEqualTo(44);
        long short1 = jdbc.sql("SELECT count(*) FROM invitation WHERE expires_at < now() + interval '40 days'").query(Long.class).single();
        assertThat(short1).isZero();
        assertThat(jdbc.sql("SELECT hold_on_rain FROM invitation_campaign").query(Boolean.class).single()).isTrue();
    }

    private void setAges() {
        // 8 khách đủ điều kiện (id tăng dần): 4 khách mua 5 ngày trước, 2 khách 50 ngày, 2 khách 200 ngày
        List<Long> ids = jdbc.sql("SELECT id FROM customer ORDER BY id").query(Long.class).list();
        int[] days = {5, 5, 5, 5, 50, 50, 200, 200, 20, 20};
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("UPDATE customer SET last_order_on = now() - make_interval(days => :d) WHERE id = :id")
                    .param("d", days[i]).param("id", ids.get(i)).update();
        }
    }

    private List<Integer> pickedAges() {
        return jdbc.sql("""
                SELECT (now()::date - c.last_order_on::date) FROM invitation i JOIN customer c ON c.id = i.customer_id ORDER BY 1""")
                .query(Integer.class).list();
    }

    @Test
    void duyetAmChonKhachTheoDoMoiLanMuaVaNgayGuiCuaDeXuat() throws Exception {
        setAges();
        long id = proposal("Khách mua trong 3 tháng", "R:NAM", 5, today());
        // thứ Hai và thứ Sáu (bit 0 và bit 4), khách mua cách đây từ 30 đến 100 ngày
        jdbc.sql("UPDATE campaign_proposal SET weekdays = 17, min_days = 30, max_days = 100 WHERE id = :id").param("id", id).update();
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrlPattern("/campaigns/*"));
        assertThat(pickedAges()).as("chỉ 2 khách mua cách đây 50 ngày được chọn").containsExactly(50, 50);
        assertThat(jdbc.sql("SELECT weekdays FROM invitation_campaign").query(Integer.class).single()).isEqualTo(17);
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
    void duyetAmChiMoiKhachDaMuaNhomHangDeXuat() throws Exception {
        List<String> phones = jdbc.sql("SELECT phone FROM customer ORDER BY id").query(String.class).list();
        delivered(phones.get(0), "Pin 20000mAh", "T0");
        delivered(phones.get(1), "Pin sạc 12V", "T1");
        delivered(phones.get(2), "Áo điều hòa nam", "T2");
        delivered(phones.get(3), "Dây sạc", "T3");
        long id = proposal("Khách đã mua pin", "R:NAM", 5, today());
        jdbc.sql("UPDATE campaign_proposal SET product_group = 'PIN' WHERE id = :id").param("id", id).update();
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrlPattern("/campaigns/*"));
        List<String> invited = jdbc.sql("SELECT c.phone FROM invitation i JOIN customer c ON c.id = i.customer_id ORDER BY c.id")
                .query(String.class).list();
        assertThat(invited).containsExactly(phones.get(0), phones.get(1));
    }

    @Test
    void trangHienKetQuaThatCuaDeXuatDaTrienKhai() throws Exception {
        long id = proposal("Rét đợt 1, miền Nam", "R:NAM", 6, today());
        mvc.perform(get("/advisor").with(user("admin"))).andExpect(content().string(not(containsString("Kết quả các đề xuất đã triển khai"))));
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()));
        mvc.perform(get("/advisor").with(user("admin")))
                .andExpect(content().string(containsString("Kết quả các đề xuất đã triển khai")))
                .andExpect(content().string(containsString("Chưa đủ khách đã nhắn để kết luận")));
        List<Long> inv = jdbc.sql("SELECT id FROM invitation ORDER BY id").query(Long.class).list();
        for (Long i : inv) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE id = :id").param("id", i).update();
        }
        jdbc.sql("UPDATE invitation SET friended_at = now() WHERE id IN (:ids)").param("ids", inv.subList(0, 2)).update();
        mvc.perform(get("/advisor").with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("2 (33%)")))
                .andExpect(content().string(not(containsString("Chưa đủ khách đã nhắn để kết luận"))))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void duyetAmLayKhachMuaGanDayNhatTruocKhiDeXuatYeuCau() throws Exception {
        setAges();
        long id = proposal("Khách vừa mua", "R:NAM", 3, today());
        jdbc.sql("UPDATE campaign_proposal SET pick_order = 'NEWEST_PURCHASE' WHERE id = :id").param("id", id).update();
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrlPattern("/campaigns/*"));
        assertThat(pickedAges()).containsExactly(5, 5, 5);
        // lọc độ mới mà không còn khách nào hợp thì báo rõ, không tạo chiến dịch
        long id2 = proposal("Khách mua rất lâu", "R:NAM", 3, today());
        jdbc.sql("UPDATE campaign_proposal SET min_days = 900 WHERE id = :id").param("id", id2).update();
        mvc.perform(post("/advisor/proposals/" + id2 + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrl("/advisor"))
                .andExpect(flash().attribute("flashBad", containsString("cách chọn khách của đề xuất")));
        assertThat(count("invitation_campaign")).isEqualTo(1);
    }

    @Test
    void duyetTaoChienDichChuaDuyetTuGuiVaKhongCoTinNaoDi() throws Exception {
        long id = proposal("Rét đợt 1, miền Nam", "R:NAM", 5, today());
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrlPattern("/campaigns/*"));
        assertThat(count("invitation_campaign")).isEqualTo(1);
        assertThat(count("invitation")).isEqualTo(5);
        assertThat(count("zalo_msg_log")).isZero();
        var row = jdbc.sql("SELECT name, message_template, geo_scope, auto_send_approved_at, auto_intake_since FROM invitation_campaign")
                .query((rs, n) -> new Object[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getObject(4), rs.getObject(5)}).single();
        assertThat(row[0]).isEqualTo("Rét đợt 1, miền Nam");
        assertThat(row[2]).isEqualTo("R:NAM");
        assertThat(row[3]).as("chưa duyệt cho tự gửi").isNull();
        assertThat(row[4]).as("chưa bật tự nhận khách mới").isNull();
        var sched = jdbc.sql("SELECT start_on, end_on, window_from, window_to, daily_cap, gap_seconds FROM invitation_campaign")
                .query((rs, n) -> new Object[]{rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class),
                        rs.getObject(3, java.time.LocalTime.class), rs.getObject(4, java.time.LocalTime.class), rs.getObject(5), rs.getObject(6)}).single();
        assertThat(sched[0]).as("ngày bắt đầu AI đề xuất được đặt vào chiến dịch").isEqualTo(today());
        assertThat(sched[1]).as("chiến dịch không còn ngày kết thúc").isNull();
        assertThat(sched[2]).isEqualTo(java.time.LocalTime.of(9, 0));
        assertThat(sched[3]).isEqualTo(java.time.LocalTime.of(11, 0));
        assertThat(sched[4]).isEqualTo(10);
        assertThat(sched[5]).as("AI không đề xuất khoảng nghỉ").isNull();
        assertThat((String) row[1]).as("chữ của AI không vào tin gửi khách").doesNotContain(ANGLE);
        var p = jdbc.sql("SELECT state, decided_by, campaign_id FROM campaign_proposal WHERE id = :id").param("id", id)
                .query((rs, n) -> new Object[]{rs.getString(1), rs.getString(2), rs.getObject(3)}).single();
        assertThat(p[0]).isEqualTo("APPROVED");
        assertThat(p[1]).isEqualTo("admin");
        assertThat(p[2]).isNotNull();
    }

    @Test
    void bamHaiLanKhongTaoHaiChienDich() throws Exception {
        long id = proposal("Đợt 1", "R:NAM", 3, today());
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()));
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrl("/advisor"))
                .andExpect(flash().attribute("flashBad", containsString("đã được xử lý")));
        assertThat(count("invitation_campaign")).isEqualTo(1);
        assertThat(count("invitation")).isEqualTo(3);
    }

    @Test
    void soKhachKhongVuotSoConDuDieuKien() throws Exception {
        long id = proposal("Đợt lớn", "R:NAM", 40, today());
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()));
        assertThat(count("invitation")).isEqualTo(8);
    }

    @Test
    void khongConKhachThiKhongTaoChienDichVaDeXuatVanChoQuyetDinh() throws Exception {
        long id = proposal("Đợt miền Bắc", "R:BAC", 5, today());
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrl("/advisor"))
                .andExpect(flash().attribute("flashBad", containsString("không còn khách nào")));
        assertThat(count("invitation_campaign")).isZero();
        assertThat(state(id)).isEqualTo("PROPOSED");
    }

    @Test
    void tamDungTatCaThiKhongDuyetDuoc() throws Exception {
        long id = proposal("Đợt 1", "R:NAM", 5, today());
        jdbc.sql("INSERT INTO app_setting (key, value) VALUES ('campaigns.paused', 'true') ON CONFLICT (key) DO UPDATE SET value = 'true'").update();
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(redirectedUrl("/advisor"))
                .andExpect(flash().attribute("flashBad", containsString("tạm dừng")));
        assertThat(count("invitation_campaign")).isZero();
        assertThat(state(id)).isEqualTo("PROPOSED");
    }

    @Test
    void boQuaGhiLyDoVaKhongDuyetDuocNuaDeXuatDaXuLy() throws Exception {
        long id = proposal("Đợt 1", "R:NAM", 5, today());
        mvc.perform(post("/advisor/proposals/" + id + "/reject").with(user("admin")).with(csrf()).param("note", "  Đang bận đơn  "))
                .andExpect(redirectedUrl("/advisor"));
        var p = jdbc.sql("SELECT state, decision_note, decided_by FROM campaign_proposal WHERE id = :id").param("id", id)
                .query((rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3)}).single();
        assertThat(p).containsExactly("REJECTED", "Đang bận đơn", "admin");
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(flash().attribute("flashBad", containsString("đã được xử lý")));
        assertThat(count("invitation_campaign")).isZero();
        mvc.perform(get("/advisor").with(user("admin")))
                .andExpect(content().string(containsString("Đang bận đơn")))
                .andExpect(content().string(containsString("Đã bỏ qua")));
    }

    @Test
    void lyDoBoQuaQuaDaiBiTuChoi() throws Exception {
        long id = proposal("Đợt 1", "R:NAM", 5, today());
        mvc.perform(post("/advisor/proposals/" + id + "/reject").with(user("admin")).with(csrf()).param("note", "x".repeat(301)))
                .andExpect(flash().attribute("flashBad", containsString("tối đa 300")));
        assertThat(state(id)).isEqualTo("PROPOSED");
    }

    @Test
    void deXuatQuaHanThanhExpiredVaKhongDuyetDuoc() throws Exception {
        long id = proposal("Đợt cũ", "R:NAM", 5, today().minusDays(1));
        mvc.perform(get("/advisor").with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Quá hạn")));
        assertThat(state(id)).isEqualTo("EXPIRED");
        mvc.perform(post("/advisor/proposals/" + id + "/approve").with(user("admin")).with(csrf()))
                .andExpect(flash().attribute("flashBad", containsString("đã được xử lý")));
        assertThat(count("invitation_campaign")).isZero();
    }

    @Test
    void xemDuocSoLieuDaGuiChoAiVaChuAiTraVe() throws Exception {
        mvc.perform(get("/advisor/runs/" + runId).with(user("admin")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("generated_on")))
                .andExpect(content().string(containsString("2026-11-23")))
                .andExpect(content().string(containsString("Số liệu đã gửi cho AI")))
                .andExpect(content().string(containsString("Chữ AI trả về")));
        mvc.perform(get("/advisor/runs/999999").with(user("admin"))).andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("Không tìm thấy lượt nhờ AI")));
    }

    @Test
    void menuCoMucDeXuatCuaAi() throws Exception {
        mvc.perform(get("/advisor").with(user("admin")))
                .andExpect(content().string(containsString("href=\"/advisor\"")));
    }
}
