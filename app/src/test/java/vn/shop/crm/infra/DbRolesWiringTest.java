package vn.shop.crm.infra;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Thử cách nối cấu hình tách tài khoản ở hồ sơ {@code prod} (application-prod.yml) như trên máy chủ: tài khoản ứng dụng {@code adh_app} được tạo TRƯỚC
 * (cài mới), ứng dụng khởi động bằng DB_USER=adh_app còn Flyway chạy migration bằng DB_MIGRATE_USER (chủ bảng). Bảng do migration tạo phải thuộc tài khoản
 * migration, và ứng dụng (đang là adh_app) vẫn đọc ghi được nhờ quyền mặc định của {@code infra/db/roles.sql}.
 */
@SpringBootTest
@ActiveProfiles({"test", "prod"})
class DbRolesWiringTest {

    private static final EmbeddedPostgres POSTGRES;
    private static final String APP_PASSWORD = "mat-khau-thu-chi-dung-trong-test";

    static {
        try {
            POSTGRES = EmbeddedPostgres.builder().start();
            String roles = Files.readString(Path.of("..", "infra", "db", "roles.sql"), StandardCharsets.UTF_8);
            try (Connection c = POSTGRES.getPostgresDatabase().getConnection(); Statement st = c.createStatement()) {
                st.execute(roles);
                st.execute("ALTER ROLE adh_app PASSWORD '" + APP_PASSWORD + "'");
            }
        } catch (IOException | java.sql.SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // Không dùng getJdbcUrl(): nó nhét ?user=postgres vào địa chỉ và đè mất DB_USER.
        registry.add("DB_URL", () -> "jdbc:postgresql://localhost:" + POSTGRES.getPort() + "/postgres");
        registry.add("DB_USER", () -> "adh_app");
        registry.add("DB_PASSWORD", () -> APP_PASSWORD);
        registry.add("DB_MIGRATE_USER", () -> "postgres");
        registry.add("DB_MIGRATE_PASSWORD", () -> "");
    }

    @Autowired
    private JdbcClient jdbc;

    @Test
    void ungDungChayBangTaiKhoanItQuyenCoMigrationChayBangTaiKhoanChu() {
        assertThat(jdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("adh_app");
        assertThat(jdbc.sql("SELECT tableowner FROM pg_tables WHERE schemaname = 'public' AND tablename = 'customer'").query(String.class).single())
                .as("bảng do Flyway tạo bằng tài khoản migration, không phải adh_app").isEqualTo("postgres");

        jdbc.sql("INSERT INTO customer (phone, name, address, segment, successful_purchases) VALUES ('0900000021', 'Khach Thu', 'Dia chi thu', 'ONE_TIME', 1)").update();
        assertThat(jdbc.sql("SELECT count(*) FROM customer WHERE phone = '0900000021'").query(Long.class).single()).isEqualTo(1L);
        jdbc.sql("DELETE FROM customer WHERE phone = '0900000021'").update();
    }
}
