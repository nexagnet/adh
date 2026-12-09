package vn.shop.crm.products;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Dựng các nhà cung cấp AI cho việc đề xuất nhóm hàng theo {@link ProductAiProperties}. */
@Configuration
@EnableConfigurationProperties(ProductAiProperties.class)
class ProductClassifierConfig {

    @Bean
    ProductClassifiers productClassifiers(ProductAiClassifier llm, ProductAiProperties props) {
        String def = props.provider().strip().toLowerCase(Locale.ROOT);
        if (!def.equals("llm") && !def.equals("jev")) {
            throw new IllegalStateException("APP_PRODUCT_AI_PROVIDER chỉ nhận llm hoặc jev.");
        }
        Map<String, ProductClassifierBackend> all = new LinkedHashMap<>();
        all.put("llm", ProductClassifierBackend.of(llm));
        all.put("jev", new JevProductClassifier(props));
        return new ProductClassifiers(all, def);
    }
}
