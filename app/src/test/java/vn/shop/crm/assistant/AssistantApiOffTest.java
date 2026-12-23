package vn.shop.crm.assistant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Mặc định tắt: kể cả có token còn hạn cũng không đọc được gì. */
class AssistantApiOffTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired AssistantToken tokens;

    @Test
    void macDinhTat() throws Exception {
        assertThat(tokens.enabled()).isFalse();
        String token = tokens.create("chu");
        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build()
                .perform(get("/api/ro/v1/overview").header("Authorization", "Bearer " + token)).andExpect(status().isNotFound());
    }
}
