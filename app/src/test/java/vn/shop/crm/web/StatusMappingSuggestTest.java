package vn.shop.crm.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.JevTestConfig;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.shipping.Carrier;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trang "Trạng thái đơn": nút nhờ AI gợi ý chỉ điền sẵn lựa chọn, không tự lưu; người bấm Lưu mới có hiệu lực. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0"})
class StatusMappingSuggestTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired ImportService imports;
    @Autowired JevTestConfig.FakeDecisionClient fake;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        fake.reset();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T9,DH9,05/01/2026 09:00:00,Chi Mai,0900000009,1 Duong A Xa B Cần Thơ,Hàng đang nằm ở bưu cục chờ chuyển hoàn\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    @Test
    void goiYChiDienSanKhongTuLuu() throws Exception {
        fake.handler = (state, qs) -> Map.of("nghia", new DecisionClient.ChoiceAnswer("RETURNING", 0.9, Map.of("RETURNING", 0.92, "KHONG_RO", 0.08)));
        mvc.perform(get("/status-mappings").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nhờ trợ lý AI gợi ý nghĩa")))
                .andExpect(content().string(not(containsString("AI gợi ý, chắc"))));
        mvc.perform(post("/status-mappings/suggest").with(csrf()).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("AI gợi ý, chắc 92%")));
        assertThat(fake.states).anyMatch(s -> s.contains("chờ chuyển hoàn") && !s.contains("0900000009"));
        // chưa lưu gì: trạng thái vẫn chưa gán
        assertThat(jdbc.sql("SELECT count(*) FROM status_mapping WHERE status_key LIKE '%cho chuyen hoan%'").query(Long.class).single()).isZero();
        assertThat(jdbc.sql("SELECT canonical_status FROM shipment WHERE tracking_no = 'T9'").query(String.class).single()).isEqualTo("UNKNOWN");
    }

    @Test
    void jevKhongChacThiKhongGoiYVaNoiRo() throws Exception {
        mvc.perform(post("/status-mappings/suggest").with(csrf()).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("chưa gợi ý được trạng thái nào")))
                .andExpect(content().string(not(containsString("AI gợi ý, chắc"))));
    }
}
