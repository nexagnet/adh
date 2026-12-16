package vn.shop.crm.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.inbox.ReplyInfo;
import vn.shop.crm.inbox.ReplyService;
import vn.shop.crm.shipping.Carrier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trang "Trợ lý AI trả lời khách" (D20) và việc chuyển người thật ở trang Tin nhắn khách (thẻ Cần xử lý, từ 16/12/2026). */
class ReplyPageTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired ImportService imports;
    @Autowired ReplyService replies;
    @Autowired ReplyInfo info;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T9,DH9,05/01/2026 09:00:00,Chi Mai,0900000009,1 Duong A Xa B Cần Thơ,Giao thành công\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    private long customer() {
        return jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000009'").query(Long.class).single();
    }

    private org.springframework.test.web.servlet.ResultActions page(Object... params) throws Exception {
        var req = get("/zalo/chat").with(user("admin").roles("OWNER"));
        for (int i = 0; i < params.length; i += 2) {
            req = req.param((String) params[i], String.valueOf(params[i + 1]));
        }
        return mvc.perform(req).andExpect(status().isOk());
    }

    @Test
    void chiChuVaoDuocTrangVaThayBangThongTinMacDinh() throws Exception {
        mvc.perform(get("/zalo/reply")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/zalo/reply").param("tab", "thong-tin").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Trợ lý AI trả lời khách")))
                .andExpect(content().string(containsString("Bảng thông tin cửa hàng")))
                .andExpect(content().string(containsString("ưu đãi riêng")))
                .andExpect(content().string(containsString("áo điều hòa")))
                .andExpect(content().string(containsString("Thử một câu")));
    }

    @Test
    void luuNacVaBangThongTin() throws Exception {
        mvc.perform(post("/zalo/reply/mode").with(user("admin").roles("OWNER")).with(csrf()).param("mode", "DRAFT"))
                .andExpect(redirectedUrl("/zalo/reply?tab=bat-tat"));
        assertThat(replies.mode()).isEqualTo(ReplyService.Mode.DRAFT);
        mvc.perform(post("/zalo/reply/mode").with(user("admin").roles("OWNER")).with(csrf()).param("mode", "AUTO"))
                .andExpect(status().isBadRequest()); // chưa tick xác nhận
        mvc.perform(post("/zalo/reply/info").with(user("admin").roles("OWNER")).with(csrf()).param("warranty", "Bảo hành 6 tháng"))
                .andExpect(redirectedUrl("/zalo/reply?tab=thong-tin"));
        assertThat(info.value("warranty")).isEqualTo("Bảo hành 6 tháng");
        assertThat(info.value("offer")).contains("ưu đãi riêng"); // ô không gửi lên thì giữ nguyên
    }

    @Test
    void thuMotCauKhiAiTatThiBaoRoKhongLuuGi() throws Exception {
        mvc.perform(post("/zalo/reply/preview").with(user("admin").roles("OWNER")).with(csrf()).param("text", "vào nhóm mất phí không"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("AI đang tắt")));
        assertThat(jdbc.sql("SELECT count(*) FROM reply_draft").query(Long.class).single()).isZero();
    }

    @Test
    void viecCoAnhThiDanMeMoZaloXem() throws Exception {
        long c = customer();
        jdbc.sql("""
                INSERT INTO reply_draft (customer_id, zalo_uid, state, reason, inbound_text, inbound_at)
                VALUES (:c, '8002', 'HANDOFF', 'KHACH_GUI_TEP', '[Khách gửi ảnh]', now())""").param("c", c).update();
        page("tab", "viec", "customer", c)
                .andExpect(content().string(containsString("Khách gửi ảnh, nhãn dán hoặc thứ không phải chữ")))
                .andExpect(content().string(containsString("Hệ thống không mở ảnh, nhãn dán, ghi âm hay tệp")));
    }

    @Test
    void viecChuyenNguoiThatHienOTrangViecVaDuocXuLyXong() throws Exception {
        long c = customer();
        jdbc.sql("""
                INSERT INTO reply_draft (customer_id, zalo_uid, state, reason, inbound_text, inbound_at)
                VALUES (:c, '8001', 'HANDOFF', 'NGOAI_PHAM_VI', 'Pin 48V giá bao nhiêu', now())""").param("c", c).update();
        page("tab", "viec")
                .andExpect(content().string(containsString("Chi Mai")))
                .andExpect(content().string(containsString("Pin 48V giá bao nhiêu")))
                .andExpect(content().string(containsString("Khách hỏi ngoài việc mời vào nhóm")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Không có việc nào đang chờ"))));
        page("tab", "viec", "customer", c)
                .andExpect(content().string(containsString("Trợ lý AI không tự trả lời tin này")))
                .andExpect(content().string(containsString("Pin 48V giá bao nhiêu")));
        mvc.perform(get("/").with(user("admin").roles("OWNER")))
                .andExpect(content().string(containsString("việc trợ lý AI chuyển cho người thật")));
        long id = replies.handoffs().get(0).id();
        mvc.perform(post("/handoffs/replies/{id}/done", id).with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(redirectedUrl("/zalo/chat?tab=viec"));
        assertThat(replies.openCount()).isZero();
        page("tab", "viec").andExpect(content().string(containsString("Không có việc nào đang chờ")));
    }

    @Test
    void viecGuiChuaRoHienCanhBaoKhongGuiLai() throws Exception {
        long c = customer();
        jdbc.sql("""
                INSERT INTO reply_draft (customer_id, zalo_uid, state, reason, detail, inbound_text, inbound_at)
                VALUES (:c, '8003', 'HANDOFF', 'GUI_CHUA_RO', 'INTERRUPTED', 'Vào nhóm mất phí không', now())""").param("c", c).update();
        page("tab", "viec", "customer", c)
                .andExpect(content().string(containsString("Chưa rõ tin trả lời đã tới khách chưa")))
                .andExpect(content().string(containsString("không gửi lại")))
                .andExpect(content().string(containsString("Mở Zalo xem khách đã nhận câu trả lời chưa")));
    }

    @Test
    void viecCoDocLanHaiCuaJevHienMucGapVaXepLenTruoc() throws Exception {
        long c = customer();
        long acct = jdbc.sql("SELECT id FROM zalo_account ORDER BY id LIMIT 1").query(Long.class).single();
        long[] ids = new long[2];
        String[] texts = {"Hỏi thường thôi", "Pin cháy rồi shop ơi"};
        double[] urgency = {0.1, 1.9};
        String[] intent = {"CAU_HOI", "KHIEU_NAI"};
        for (int i = 0; i < 2; i++) {
            long msg = jdbc.sql("""
                    INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at, bridge_seq)
                    VALUES (:a, :c, 'IN', 'KHACH', :b, now(), :s) RETURNING id""").param("a", acct).param("c", c).param("b", texts[i]).param("s", 9000 + i)
                    .query(Long.class).single();
            ids[i] = jdbc.sql("""
                    INSERT INTO reply_draft (account_id, customer_id, zalo_uid, state, reason, inbound_text, inbound_at, last_message_id, created_at)
                    VALUES (:a, :c, :u, 'HANDOFF', 'NGOAI_PHAM_VI', :b, now(), :m, now() - make_interval(mins => :age)) RETURNING id""")
                    .param("a", acct).param("c", c).param("u", "810" + i).param("b", texts[i]).param("m", msg).param("age", i == 0 ? 0 : 30)
                    .query(Long.class).single();
            jdbc.sql("""
                    INSERT INTO inbox_second_reading (message_id, account_id, route, mode, model, prompt_version, deepseek_outcome, jev_intent, jev_intent_conf,
                        p_tu_choi, p_khieu_nai, p_muon_mua, p_cau_hoi, p_dong_y, p_khac, p_khong_ro, p_stop, p_human, p_safety, urgency, latency_ms)
                    VALUES (:m, :a, 'ACTIVE', 'SHADOW', 'jev-1.14.0', 'v1', 'OK', :i, 0.9, 0, 0, 0, 0, 0, 0, 0, 0, 0.5, 0, :u, 100)""")
                    .param("m", msg).param("a", acct).param("i", intent[i]).param("u", urgency[i]).update();
        }
        String html = page("tab", "viec", "customer", c)
                .andExpect(content().string(containsString("Jev đọc tin này: Phàn nàn hoặc báo lỗi, mức Gấp")))
                .andExpect(content().string(containsString("Jev đọc tin này: Đang hỏi, mức Bình thường")))
                .andReturn().getResponse().getContentAsString();
        // việc cũ hơn nhưng gấp nằm trước việc mới nhưng bình thường
        assertThat(html.indexOf("Pin cháy rồi shop ơi")).isLessThan(html.indexOf("Hỏi thường thôi"));
    }

    @Test
    void nhapHienOTrangTroLyKemNutDaXuLy() throws Exception {
        long c = customer();
        jdbc.sql("""
                INSERT INTO reply_draft (customer_id, zalo_uid, state, inbound_text, reply_text, inbound_at)
                VALUES (:c, '8002', 'DRAFT', 'Vào nhóm mất phí không', 'Dạ không mất phí ạ.', now())""").param("c", c).update();
        mvc.perform(get("/zalo/reply").with(user("admin").roles("OWNER")))
                .andExpect(content().string(containsString("Nháp trợ lý soạn")))
                .andExpect(content().string(containsString("Dạ không mất phí ạ.")));
    }

    @Test
    void trangCoKhoiHoSoKhachVaLuuDanhSachTruongDuocGui() throws Exception {
        mvc.perform(get("/zalo/reply").param("tab", "nang-cao").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Hồ sơ khách gửi cho AI")))
                .andExpect(content().string(containsString("Khu vực của khách")))
                .andExpect(content().string(containsString("mẫu giả")));
        mvc.perform(post("/zalo/reply/context").with(user("admin").roles("OWNER")).with(csrf()).param("field", "khu_vuc").param("field", "nhom"))
                .andExpect(redirectedUrl("/zalo/reply?tab=nang-cao"));
        assertThat(replies.context().enabled()).extracting(vn.shop.crm.inbox.ReplyContext.Field::key).containsExactly("khu_vuc", "nhom");
        mvc.perform(post("/zalo/reply/context").with(user("admin").roles("OWNER")).with(csrf())).andExpect(redirectedUrl("/zalo/reply?tab=nang-cao"));
        assertThat(replies.context().enabled()).isEmpty();
        mvc.perform(post("/zalo/reply/context").with(csrf())).andExpect(status().is3xxRedirection()); // chưa đăng nhập
    }

    @Test
    void tabCauDaDuyetThemSuaBatTatVaChinhNac() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/zalo/reply").param("tab", "cau-duyet").with(owner))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Jev chọn thay vì AI viết")))
                .andExpect(content().string(containsString("Chạy bóng")));
        mvc.perform(post("/zalo/reply/approved/starters").with(owner).with(csrf())).andExpect(redirectedUrl("/zalo/reply?tab=cau-duyet"));
        mvc.perform(get("/zalo/reply").param("tab", "cau-duyet").with(owner))
                .andExpect(content().string(containsString("Nhóm Zalo là gì")))
                .andExpect(content().string(containsString("Đang tắt")));
        mvc.perform(post("/zalo/reply/approved").with(owner).with(csrf()).param("label", "Câu thử")
                        .param("description", "Khách hỏi một câu thử nghiệm nào đó").param("body", "Dạ vâng ạ, em ghi nhận ạ."))
                .andExpect(redirectedUrl("/zalo/reply?tab=cau-duyet"));
        long id = jdbc.sql("SELECT id FROM approved_reply WHERE label = 'Câu thử'").query(Long.class).single();
        mvc.perform(post("/zalo/reply/approved/" + id + "/active").with(owner).with(csrf()).param("on", "true"))
                .andExpect(redirectedUrl("/zalo/reply?tab=cau-duyet"));
        assertThat(jdbc.sql("SELECT active FROM approved_reply WHERE id = :i").param("i", id).query(Boolean.class).single()).isTrue();
        mvc.perform(post("/zalo/reply/pick-mode").with(owner).with(csrf()).param("mode", "SHADOW"))
                .andExpect(redirectedUrl("/zalo/reply?tab=cau-duyet"));
        mvc.perform(post("/zalo/reply/approved/" + id + "/delete").with(owner).with(csrf())).andExpect(redirectedUrl("/zalo/reply?tab=cau-duyet"));
        mvc.perform(post("/zalo/reply/approved/starters").with(csrf())).andExpect(status().is3xxRedirection()); // chưa đăng nhập
    }

    @Test
    void tabJevHienTinhTrangThuMotCauVaBangSoSanh() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/zalo/reply").param("tab", "jev").with(owner))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Jev: người đọc thứ hai")))
                .andExpect(content().string(containsString("Thử một câu với Jev")))
                .andExpect(content().string(containsString("Chưa có tin khách nào được Jev đọc")));
        // Jev đang tắt trong test: nút Thử báo không trả lời được chứ không lỗi, và chữ đã che không lộ số điện thoại.
        mvc.perform(post("/zalo/reply/jev-try").with(owner).with(csrf()).param("text", "thôi khỏi, gọi 0900000009 nhé"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Jev không trả lời được")));
        mvc.perform(post("/zalo/reply/jev-try").with(csrf()).param("text", "x")).andExpect(status().is3xxRedirection()); // chưa đăng nhập
    }
}
