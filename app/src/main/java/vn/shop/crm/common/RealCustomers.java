package vn.shop.crm.common;

/**
 * Một định nghĩa duy nhất cho "khách thật" khi đếm số liệu: có số điện thoại và số đó không nằm trong danh sách số thử
 * ({@code zalo_test_number}). Mọi màn đếm lời mời (Tổng quan, Chiến dịch, Báo cáo sức khỏe, Hiệu quả, tóm tắt tuần) dùng chung điều kiện
 * này để ra cùng một con số (báo cáo rà soát 15/12/2026, T1). Chỉ dùng để ĐẾM; không dùng để chặn hay cho phép gửi tin.
 */
public final class RealCustomers {

    /** Điều kiện SQL trên bảng {@code customer} có bí danh {@code c}. */
    public static final String NOT_TEST_C = "(c.phone IS NOT NULL AND c.phone NOT IN (SELECT t.phone FROM zalo_test_number t))";

    private RealCustomers() {
    }
}
