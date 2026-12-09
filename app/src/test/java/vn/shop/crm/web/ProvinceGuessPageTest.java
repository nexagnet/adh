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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trang "Đoán tỉnh bằng AI": hỏi AI, xem nhãn "AI đoán", xác nhận mới ghi tỉnh. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0", "app.jev.daily-limit=100000"})
class ProvinceGuessPageTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired ImportService imports;
    @Autowired JevTestConfig.FakeDecisionClient fake;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        fake.reset();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T9,DH9,05/01/2026 09:00:00,Chi Mai,0900000009,\"Xóm Mới, Xã Phú Lương, Huyện Đại Từ\",Giao hàng thành công\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    @Test
    void hoiXemRoiXacNhanMoiGhiTinh() throws Exception {
        fake.handler = (state, qs) -> Map.of("tinh", new DecisionClient.ChoiceAnswer("thai_nguyen", 0.97, Map.of("thai_nguyen", 0.97, "KHONG_RO", 0.03)));
        mvc.perform(get("/province-guesses").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Nhờ trợ lý AI đoán tỉnh")));
        mvc.perform(post("/province-guesses/run").with(csrf()).with(user("admin").roles("OWNER")))
                .andExpect(status().is3xxRedirection());
        mvc.perform(get("/province-guesses").with(user("admin").roles("OWNER")))
                .andExpect(content().string(containsString("AI đoán")))
                .andExpect(content().string(containsString("Thái Nguyên")));
        long id = jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000009'").query(Long.class).single();
        assertThat(jdbc.sql("SELECT province FROM customer WHERE id = :id").param("id", id).query(String.class).optional().orElse(null)).isNull();
        mvc.perform(post("/province-guesses/accept").param("pick", String.valueOf(id)).with(csrf()).with(user("admin").roles("OWNER")))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.sql("SELECT province FROM customer WHERE id = :id").param("id", id).query(String.class).single()).isEqualTo("thai-nguyen");
    }
}
