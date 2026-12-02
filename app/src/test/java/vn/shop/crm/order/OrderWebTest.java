package vn.shop.crm.order;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class OrderWebTest extends AbstractPostgresTest {

    @Autowired
    WebApplicationContext context;
    @Autowired
    ProductService products;
    @Autowired
    OrderService orders;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void lapDonTuFormRoiXemChiTiet() throws Exception {
        var owner = user("admin").roles("OWNER");
        long ao = products.create("Áo điều hòa", "L", "250000", null, 400, "admin");
        mvc.perform(get("/orders")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/orders").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Tạo đơn nhanh")))
                .andExpect(content().string(containsString("name=\"qty_" + ao + "\"")));
        mvc.perform(post("/orders").with(owner).with(csrf()).param("phone", "0912345678").param("name", "Bác Lan")
                        .param("address", "phường Ba Đình, Hà Nội").param("qty_" + ao, "2"))
                .andExpect(redirectedUrlPattern("/orders/*"));
        long id = orders.list(null, 1).getFirst().id();
        mvc.perform(get("/orders/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("500.000 đ")))
                .andExpect(content().string(containsString("Phường Ba Đình")));
        mvc.perform(get("/orders").param("status", "NHAP").with(owner))
                .andExpect(content().string(containsString("2 × Áo điều hòa (L)")));
        assertThat(orders.count(OrderStatus.NHAP)).isEqualTo(1);
    }
}
