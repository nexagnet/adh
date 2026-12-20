-- Tài khoản ỨNG DỤNG `adh_app` của cơ sở dữ liệu Adh: chỉ đọc ghi dữ liệu, không sửa được cấu trúc bảng. Chạy lại bao nhiêu lần cũng được (idempotent),
-- bằng tài khoản chủ của bảng (crm, tài khoản chạy migration):
--   infra/db-roles-setup.sh     (script này còn đặt mật khẩu; tệp này KHÔNG chứa mật khẩu)
-- Vì sao: trước đây ứng dụng chạy bằng `crm`, là siêu người dùng của container Postgres (xóa bảng, đọc tệp máy chủ, đổi mọi tài khoản). Quy tắc dùng chung VPS
-- (nexagnet/hub, docs/QUY-TAC-DUNG-VPS.md mục 5) đòi tách làm hai: tài khoản MIGRATION (sửa được bảng; hiện vẫn là `crm`, chỉ Flyway dùng lúc khởi động và người
-- vận hành dùng) và tài khoản ỨNG DỤNG (tệp này). Việc biến tài khoản migration thành không-siêu-người-dùng (đổi chủ bảng) là bước sau, chưa làm.
-- Mật khẩu và việc đổi sang tài khoản này do script và `infra/.env` lo; chưa bật DB_APP_USER trong .env thì ứng dụng vẫn chạy bằng crm như cũ.
--
-- Quyền của adh_app: kết nối, đọc ghi (SELECT, INSERT, UPDATE, DELETE) mọi bảng trong schema public và dùng dãy số của chúng. KHÔNG có: tạo/sửa/xóa bảng,
-- TRUNCATE, đọc lịch sử migration (flyway_schema_history), siêu người dùng, tạo tài khoản hay cơ sở dữ liệu. Bảng MỚI do migration tạo sau này tự được cấp
-- quyền đọc ghi nhờ ALTER DEFAULT PRIVILEGES bên dưới (áp cho bảng do tài khoản đang chạy tệp này tạo, tức crm).
-- Không đụng quyền của PUBLIC hay của analytics_ro (tài khoản chỉ-đọc phân tích có tệp riêng: infra/analytics/setup.sql).

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'adh_app') THEN
        CREATE ROLE adh_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
    END IF;
END $$;
-- 14 = kho kết nối của ứng dụng (Hikari mặc định tối đa 10) cộng 4 chỗ dự phòng lúc khởi động lại. Postgres chung chỉ có max_connections=20,
-- còn phải chừa chỗ cho analytics_ro (3), sao lưu và người vận hành; đừng nâng con số này mà không tính lại.
ALTER ROLE adh_app WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS CONNECTION LIMIT 14;
-- Dây an toàn: truy vấn nào quá 5 phút hay giao dịch bỏ treo quá 10 phút thì bị hủy (ứng dụng chạy lệnh nhập đơn, báo cáo; mỗi lệnh đều ngắn hơn nhiều).
ALTER ROLE adh_app SET statement_timeout = '300s';
ALTER ROLE adh_app SET idle_in_transaction_session_timeout = '10min';

DO $$
BEGIN
    EXECUTE format('GRANT CONNECT ON DATABASE %I TO adh_app', current_database());
END $$;
GRANT USAGE ON SCHEMA public TO adh_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO adh_app;
GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO adh_app;
-- Lịch sử migration chỉ tài khoản migration cần.
DO $$
BEGIN
    IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
        REVOKE ALL ON TABLE public.flyway_schema_history FROM adh_app;
    END IF;
END $$;
-- Bảng và dãy số MỚI do tài khoản đang chạy tệp này (crm) tạo ở các migration sau.
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO adh_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO adh_app;
