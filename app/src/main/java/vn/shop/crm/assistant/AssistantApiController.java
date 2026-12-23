package vn.shop.crm.assistant;

import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** API chỉ đọc cho trợ lý Claude trên PC. Chỉ có GET, không tham số. Cửa vào: {@link AssistantApiFilter}. */
@RestController
@RequestMapping("/api/ro/v1")
class AssistantApiController {

    private final AssistantStats stats;

    AssistantApiController(AssistantStats stats) {
        this.stats = stats;
    }

    /** Bản mô tả hệ thống viết sẵn (nghiệp vụ, thuật ngữ, cách đọc số), không có dữ liệu. */
    @GetMapping(value = "/about", produces = "text/plain;charset=UTF-8")
    String about() throws IOException {
        return new ClassPathResource("assistant/gioi-thieu.md").getContentAsString(StandardCharsets.UTF_8);
    }

    @GetMapping("/overview")
    AssistantStats.Overview overview() {
        return stats.overview();
    }

    @GetMapping("/health")
    AssistantStats.Health health() {
        return stats.health();
    }

    @GetMapping("/imports")
    AssistantStats.Imports imports() {
        return stats.imports();
    }
}
