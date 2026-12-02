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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class ProductWebTest extends AbstractPostgresTest {

    @Autowired
    WebApplicationContext context;
    @Autowired
    ProductService products;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void trangBangGiaCanDangNhapVaCoMenu() throws Exception {
        mvc.perform(get("/products")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/products").with(user("admin").roles("OWNER"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Chưa có mặt hàng nào")))
                .andExpect(content().string(containsString("Bảng giá")));
    }

    @Test
    void themQuaFormCanCsrfRoiHienRaTrenTrang() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(post("/products").with(owner).param("name", "Áo").param("price", "250000").param("weightGram", "400"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/products").with(owner).with(csrf()).param("name", "Áo điều hòa").param("variant", "L")
                        .param("price", "250.000").param("weightGram", "400"))
                .andExpect(redirectedUrl("/products"));
        assertThat(products.all()).hasSize(1);
        mvc.perform(get("/products").with(owner))
                .andExpect(content().string(containsString("Áo điều hòa (L)")))
                .andExpect(content().string(containsString("250.000 đ")))
                .andExpect(content().string(containsString("Lịch sử thay đổi gần đây")));
    }
}
