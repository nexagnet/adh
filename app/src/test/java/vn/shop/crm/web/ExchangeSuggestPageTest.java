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
import vn.shop.crm.contact.ExchangeMarkers;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.stream.Collectors;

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

/** Trang "Cách nhận biết đơn đổi": gợi ý hiện kèm nhãn "AI đoán" và số khớp; chỉ từ được tick mới được lưu. */
@Import(JevTestConfig.class)
@TestPropertySource(properties = {"app.jev.enabled=true", "app.jev.api-key=khoa-thu", "app.jev.model=jev-1.14.0"})
class ExchangeSuggestPageTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired ImportService imports;
    @Autowired ExchangeMarkers markers;
    @Autowired JevTestConfig.FakeDecisionClient fake;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        fake.reset();
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        StringBuilder csv = new StringBuilder("Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n");
        for (int i = 1; i <= 12; i++) {
            csv.append("T").append(i).append(",").append(i > 10 ? "DOI" : "DH").append(i).append(",05/01/2026 09:00:00,Chi Mai,09000000")
                    .append(String.format("%02d", i)).append(",1 Duong A Xa B Cần Thơ,Giao thành công,Áo điều hòa\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    @Test
    void goiYRoiTickMoiLuu() throws Exception {
        fake.handler = (state, qs) -> qs.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                e -> (DecisionClient.Answer) new DecisionClient.NoulAnswer(JevTestConfig.text(e.getValue()).contains("«doi»") ? 0.97 : 0.0)));
        mvc.perform(get("/exchange-markers").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Cách nhận biết đơn đổi")))
                .andExpect(content().string(containsString("Chưa cài từ khóa nào")));
        mvc.perform(post("/exchange-markers/suggest").with(csrf()).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("AI đoán, chắc 97%")))
                .andExpect(content().string(containsString("ORDER_REF:doi")));
        assertThat(markers.get().isEmpty()).isTrue();
        mvc.perform(post("/exchange-markers/apply").with(csrf()).with(user("admin").roles("OWNER"))
                        .param("pick", "ORDER_REF:doi").param("pick", "KHONG_CO:abc").param("pick", "GOODS:a b"))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/exchange-markers"));
        assertThat(markers.get().orderRef()).containsExactly("doi");
        assertThat(markers.get().goods()).isEmpty();
    }

    @Test
    void chuaDangNhapThiKhongVaoDuoc() throws Exception {
        mvc.perform(get("/exchange-markers")).andExpect(status().is3xxRedirection());
        mvc.perform(post("/exchange-markers/apply").with(csrf())).andExpect(status().is3xxRedirection());
    }
}
