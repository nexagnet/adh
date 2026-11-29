package vn.shop.crm.analytics;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Khóa tài khoản chỉ-đọc dùng để phân tích dữ liệu ({@code infra/analytics/setup.sql}): không đọc được số điện thoại, tên, địa chỉ, mã Zalo, không ghi được,
 * và mọi cột của cơ sở dữ liệu đều đã được phân loại (cột mới mà chưa phân loại làm test này đỏ, để không ai quên quyết định có cho đọc hay không).
 */
class AnalyticsAccessTest extends AbstractPostgresTest {

    private static final Path SETUP = Path.of("..", "infra", "analytics", "setup.sql");
    private static final Pattern ROW = Pattern.compile("^\\s*\\('([a-z0-9_]+)', '([a-z0-9_]+)', '([AX])'\\),?\\s*$", Pattern.MULTILINE);

    @Autowired
    private DataSource dataSource;

    private static String script() throws Exception {
        return Files.readString(SETUP, StandardCharsets.UTF_8);
    }

    private void applySetup() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute(script()); // chạy lại nhiều lần cũng phải được (idempotent)
            st.execute(script());
        }
    }

    @Test
    void moiCotCuaCoSoDuLieuDaDuocPhanLoai() throws Exception {
        Set<String> classified = new TreeSet<>();
        Matcher m = ROW.matcher(script());
        while (m.find()) {
            classified.add(m.group(1) + "." + m.group(2));
        }
        Set<String> actual = new TreeSet<>(jdbc.sql("""
                SELECT table_name || '.' || column_name FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'""").query(String.class).list());

        Set<String> missing = new TreeSet<>(actual);
        missing.removeAll(classified);
        assertThat(missing)
                .as("Cột mới chưa được phân loại. Thêm mỗi cột một dòng vào infra/analytics/setup.sql: 'A' nếu CHO phân tích đọc, 'X' nếu là dữ liệu cá nhân, "
                        + "mã Zalo, link, token, nội dung tin hoặc văn bản tự do của khách (quy tắc 5 trong CLAUDE.md)")
                .isEmpty();
        Set<String> stale = new TreeSet<>(classified);
        stale.removeAll(actual);
        assertThat(stale).as("Dòng phân loại cho cột không còn tồn tại; xóa khỏi infra/analytics/setup.sql").isEmpty();
    }

    @Test
    void khongDocDuocDuLieuCaNhanVaKhongGhiDuoc() throws Exception {
        applySetup();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("INSERT INTO customer (phone, name, address, segment, successful_purchases) VALUES ('0900000001', 'Khach Thu', 'Dia chi thu', 'ONE_TIME', 1)");
            st.execute("SET ROLE analytics_ro");

            // đọc được cột không nhạy cảm
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM customer WHERE successful_purchases >= 0")) {
                assertThat(rs.next()).isTrue();
            }
            // số điện thoại, tên, địa chỉ: cấm, kể cả khi dùng SELECT * hay dùng trong điều kiện lọc
            assertDenied(st, "SELECT phone FROM customer");
            assertDenied(st, "SELECT name FROM customer");
            assertDenied(st, "SELECT address FROM customer");
            assertDenied(st, "SELECT * FROM customer");
            assertDenied(st, "SELECT id FROM customer WHERE phone = '0900000001'");
            assertDenied(st, "SELECT receiver_phone FROM shipment");
            assertDenied(st, "SELECT receiver_address FROM shipment");
            assertDenied(st, "SELECT zalo_uid FROM invitation");
            assertDenied(st, "SELECT token FROM invitation");
            assertDenied(st, "SELECT invite_link FROM zalo_group");
            assertDenied(st, "SELECT phone FROM zalo_test_number");
            assertDenied(st, "SELECT value FROM app_setting");
            assertDenied(st, "SELECT version FROM flyway_schema_history");
            // không ghi, không xóa, không tạo gì
            assertDenied(st, "INSERT INTO customer (phone) VALUES ('0900000002')");
            assertDenied(st, "UPDATE customer SET segment = 'X'");
            assertDenied(st, "DELETE FROM ai_usage");
            assertDenied(st, "CREATE TABLE analytics_ro_thu (id int)");
            // không đọc được tệp của máy chủ
            assertDenied(st, "SELECT pg_read_file('/etc/passwd')");

            // khách thuộc số thử chỉ lộ mã, không lộ số
            st.execute("RESET ROLE");
            st.execute("INSERT INTO zalo_test_number (phone, note, created_by) VALUES ('0900000001', 'thu', 'test')");
            st.execute("SET ROLE analytics_ro");
            try (ResultSet rs = st.executeQuery("SELECT count(*) FROM analytics_test_customer_ids()")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong(1)).isEqualTo(1);
            }
            st.execute("RESET ROLE");
        }
    }

    @Test
    void taiKhoanChiDocMacDinhVaKhongCoMatKhau() throws Exception {
        applySetup();
        var config = jdbc.sql("SELECT array_to_string(rolconfig, ',') FROM pg_roles WHERE rolname = 'analytics_ro'").query(String.class).single();
        assertThat(config).contains("default_transaction_read_only=on").contains("statement_timeout=20s");
        var row = jdbc.sql("SELECT rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls, rolconnlimit FROM pg_roles WHERE rolname = 'analytics_ro'")
                .query((rs, i) -> new boolean[]{rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3), rs.getBoolean(4), rs.getBoolean(5), rs.getInt(6) == 3}).single();
        assertThat(row).containsExactly(false, false, false, false, false, true);
        assertThat(jdbc.sql("SELECT rolpassword IS NULL FROM pg_authid WHERE rolname = 'analytics_ro'").query(Boolean.class).single()).isTrue();
    }

    private static void assertDenied(Statement st, String sql) {
        assertThatThrownBy(() -> st.execute(sql)).as(sql).isInstanceOf(SQLException.class);
        // sau lỗi giao dịch bị hủy; autocommit nên không cần ROLLBACK
    }
}
