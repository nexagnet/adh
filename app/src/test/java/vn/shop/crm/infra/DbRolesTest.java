package vn.shop.crm.infra;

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
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Khóa tài khoản ỨNG DỤNG ít quyền {@code adh_app} ({@code infra/db/roles.sql}): đọc ghi được mọi bảng nghiệp vụ nhưng không sửa được cấu trúc, không xóa sạch bảng,
 * không đọc lịch sử migration, không phải siêu người dùng; bảng MỚI do migration tạo sau này tự được cấp quyền đọc ghi (ALTER DEFAULT PRIVILEGES).
 * Test chạy bằng tài khoản chủ của cơ sở dữ liệu thử rồi {@code SET ROLE adh_app}, giống cách AnalyticsAccessTest thử analytics_ro.
 */
class DbRolesTest extends AbstractPostgresTest {

    private static final Path ROLES = Path.of("..", "infra", "db", "roles.sql");

    @Autowired
    private DataSource dataSource;

    private void applyRoles() throws Exception {
        String sql = Files.readString(ROLES, StandardCharsets.UTF_8);
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute(sql); // chạy lại nhiều lần cũng phải được (idempotent)
            st.execute(sql);
        }
    }

    @Test
    void taiKhoanUngDungKhongPhaiSieuNguoiDungVaCoGioiHanKetNoi() throws Exception {
        applyRoles();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls, rolcanlogin, rolconnlimit "
                     + "FROM pg_roles WHERE rolname = 'adh_app'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getBoolean("rolsuper")).isFalse();
            assertThat(rs.getBoolean("rolcreatedb")).isFalse();
            assertThat(rs.getBoolean("rolcreaterole")).isFalse();
            assertThat(rs.getBoolean("rolreplication")).isFalse();
            assertThat(rs.getBoolean("rolbypassrls")).isFalse();
            assertThat(rs.getBoolean("rolcanlogin")).isTrue();
            assertThat(rs.getInt("rolconnlimit")).isEqualTo(14);
        }
    }

    @Test
    void moiBangNghiepVuDocGhiDuocVaLichSuMigrationThiKhong() throws Exception {
        applyRoles();
        List<String> noPrivilege = jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND c.relname <> 'flyway_schema_history'
                  AND NOT (has_table_privilege('adh_app', c.oid, 'SELECT') AND has_table_privilege('adh_app', c.oid, 'INSERT')
                           AND has_table_privilege('adh_app', c.oid, 'UPDATE') AND has_table_privilege('adh_app', c.oid, 'DELETE'))
                ORDER BY 1""").query(String.class).list();
        assertThat(noPrivilege).as("bảng thiếu quyền đọc ghi của adh_app").isEmpty();

        List<String> tooMuch = jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')
                  AND (has_table_privilege('adh_app', c.oid, 'TRUNCATE') OR has_table_privilege('adh_app', c.oid, 'REFERENCES')
                       OR has_table_privilege('adh_app', c.oid, 'TRIGGER'))
                ORDER BY 1""").query(String.class).list();
        assertThat(tooMuch).as("bảng adh_app có quyền thừa (TRUNCATE/REFERENCES/TRIGGER)").isEmpty();

        List<String> sequences = jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND c.relkind = 'S'
                  AND NOT (has_sequence_privilege('adh_app', c.oid, 'USAGE') AND has_sequence_privilege('adh_app', c.oid, 'SELECT'))
                ORDER BY 1""").query(String.class).list();
        assertThat(sequences).as("dãy số thiếu quyền của adh_app").isEmpty();

        assertThat(jdbc.sql("SELECT has_table_privilege('adh_app', 'flyway_schema_history', 'SELECT')").query(Boolean.class).single()).isFalse();
    }

    @Test
    void ungDungGhiDuocDuLieuNhungKhongSuaDuocCauTrucHayLayDuLieuHeThong() throws Exception {
        applyRoles();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            st.execute("SET ROLE adh_app");
            try {
                // việc ứng dụng làm hằng ngày: chèn (dùng dãy số), đọc, sửa, xóa
                st.execute("INSERT INTO customer (phone, name, address, segment, successful_purchases) VALUES ('0900000011', 'Khach Thu', 'Dia chi thu', 'ONE_TIME', 1)");
                try (ResultSet rs = st.executeQuery("SELECT count(*) FROM customer WHERE phone = '0900000011'")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getLong(1)).isEqualTo(1);
                }
                st.execute("UPDATE customer SET name = 'Khach Thu 2' WHERE phone = '0900000011'");
                st.execute("DELETE FROM customer WHERE phone = '0900000011'");
                try (ResultSet rs = st.executeQuery("SELECT pg_advisory_xact_lock(42)")) { // GroupService dùng khóa tư vấn
                    assertThat(rs.next()).isTrue();
                }

                st.execute("BEGIN");
                st.execute("LOCK TABLE advisor_run IN SHARE ROW EXCLUSIVE MODE"); // AdvisorStore khóa bảng này khi tạo lượt chạy
                st.execute("ROLLBACK");

                // không được: sửa cấu trúc, xóa sạch, tạo bảng, đọc lịch sử migration, đọc tệp máy chủ, tạo tài khoản
                assertDenied(st, "CREATE TABLE adh_app_thu (id int)");
                assertDenied(st, "ALTER TABLE customer ADD COLUMN x int");
                assertDenied(st, "DROP TABLE customer");
                assertDenied(st, "TRUNCATE customer");
                assertDenied(st, "SELECT version FROM flyway_schema_history");
                assertDenied(st, "SELECT pg_read_file('/etc/passwd')");
                assertDenied(st, "CREATE ROLE adh_app_khac LOGIN");
                assertDenied(st, "CREATE EXTENSION IF NOT EXISTS pgcrypto");
            } finally {
                st.execute("RESET ROLE");
            }
        }
    }

    @Test
    void bangMoiDoMigrationTaoSauNayTuDuocCapQuyen() throws Exception {
        applyRoles();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            // Mô phỏng một migration tương lai: tài khoản chủ tạo bảng và dãy số mới sau khi quyền đã được cấp.
            st.execute("CREATE TABLE db_roles_bang_moi (id serial PRIMARY KEY, ten text)");
            try {
                st.execute("SET ROLE adh_app");
                try {
                    st.execute("INSERT INTO db_roles_bang_moi (ten) VALUES ('a')");
                    st.execute("UPDATE db_roles_bang_moi SET ten = 'b'");
                    try (ResultSet rs = st.executeQuery("SELECT ten FROM db_roles_bang_moi")) {
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getString(1)).isEqualTo("b");
                    }
                    st.execute("DELETE FROM db_roles_bang_moi");
                    assertDenied(st, "TRUNCATE db_roles_bang_moi");
                } finally {
                    st.execute("RESET ROLE");
                }
            } finally {
                st.execute("DROP TABLE db_roles_bang_moi");
            }
        }
    }

    private static void assertDenied(Statement st, String sql) {
        assertThatThrownBy(() -> {
            try (ResultSet rs = st.execute(sql) ? st.getResultSet() : null) {
                if (rs != null) {
                    while (rs.next()) { /* đọc hết để lộ lỗi muộn */ }
                }
            }
        }).as("phải bị từ chối: " + sql).isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(e.getMessage()).containsAnyOf("permission denied", "must be owner"));
    }
}
