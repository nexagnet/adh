package vn.shop.crm.advisor;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** Nhịp gửi và mức chắc của thẻ đề xuất: thuần tính toán từ con số, không cơ sở dữ liệu. */
class ProposalCardTest {

    // 2026-12-01 là thứ Ba.
    static final LocalDate TUE = LocalDate.of(2026, 12, 1);

    @Test
    void loChiaTheoHanMucNgayVaNgayCuoiDuKien() {
        var s = ProposalCard.schedule(TUE, TUE.plusDays(6), null, 10, 40);
        assertThat(s.sendDays()).isEqualTo(4);
        assertThat(s.allowedDays()).isEqualTo(7);
        assertThat(s.fits()).isTrue();
        assertThat(s.finishOn()).isEqualTo(TUE.plusDays(3));
        assertThat(s.days()).extracting(ProposalCard.Day::state).containsExactly("on", "on", "on", "on", "idle", "idle", "idle");
        assertThat(s.days().getFirst().weekday()).isEqualTo("T3");
        assertThat(s.days().getFirst().date()).isEqualTo("01/12");
    }

    @Test
    void ngayKhongDuocGuiBiGachVaKhongTinhVaoLo() {
        // chỉ gửi thứ Ba (bit 1) và thứ Năm (bit 3): trong 7 ngày từ thứ Ba có 2 ngày gửi
        int weekdays = (1 << 1) | (1 << 3);
        var s = ProposalCard.schedule(TUE, TUE.plusDays(6), weekdays, 10, 15);
        assertThat(s.allowedDays()).isEqualTo(2);
        assertThat(s.capacity()).isEqualTo(20);
        assertThat(s.sendDays()).isEqualTo(2);
        assertThat(s.fits()).isTrue();
        assertThat(s.days()).extracting(ProposalCard.Day::state).containsExactly("on", "skip", "on", "skip", "skip", "skip", "skip");
    }

    @Test
    void loQuaLonSoVoiSoNgayGuiThiBaoKhongKip() {
        var s = ProposalCard.schedule(TUE, TUE.plusDays(1), null, 10, 40);
        assertThat(s.fits()).isFalse();
        assertThat(s.capacity()).isEqualTo(20);
        assertThat(s.sendDays()).isEqualTo(4);
    }

    @Test
    void khongCoNgayNaoDuocGuiVaLoRong() {
        var none = ProposalCard.schedule(TUE, TUE, 1 << 0, 10, 5); // chỉ thứ Hai, mà ngày duy nhất là thứ Ba
        assertThat(none.allowedDays()).isZero();
        assertThat(none.finishOn()).isNull();
        assertThat(none.fits()).isFalse();
        var empty = ProposalCard.schedule(TUE, TUE.plusDays(2), null, 10, 0);
        assertThat(empty.sendDays()).isZero();
        assertThat(empty.fits()).isTrue();
        assertThat(empty.days()).extracting(ProposalCard.Day::state).containsOnly("idle");
    }

    @Test
    void chuNhatGoiLaCN() {
        var s = ProposalCard.schedule(LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 6), null, 10, 5);
        assertThat(s.days()).extracting(ProposalCard.Day::weekday).containsExactly("T7", "CN");
    }

    @Test
    void thoiTietChuaHopHoacChuaRoThiDenKhongXanh() {
        var cold = ProposalCard.light(50, 40, 40, false, "CHUA_HOP", "Chưa hợp: nóng cảm nhận khoảng 21°C, cần từ 31°C.");
        assertThat(cold.level()).isEqualTo("KHONG_NONG");
        assertThat(cold.css()).isEqualTo("bad");
        assertThat(cold.reasons().getFirst()).contains("21°C");
        var unknown = ProposalCard.light(50, 40, 40, false, null, null);
        assertThat(unknown.level()).isEqualTo("CAN_DE_Y");
        assertThat(unknown.reasons()).anyMatch(r -> r.contains("Chưa rõ thời tiết"));
        var firstTry = ProposalCard.light(2, 40, 40, false, null, null);
        assertThat(firstTry.level()).isEqualTo("THU");
        assertThat(firstTry.reasons()).anyMatch(r -> r.contains("Chưa rõ thời tiết"));
        var very = ProposalCard.heat("RAT_HOP", "Rất hợp: nóng cảm nhận khoảng 38°C, độ ẩm khoảng 62%, ít mưa.");
        assertThat(very.css()).isEqualTo("ok");
        assertThat(very.label()).isEqualTo("Rất hợp");
        assertThat(very.reasons().getFirst()).contains("38°C");
        assertThat(ProposalCard.heat("HOP", "Hợp: x.").label()).isEqualTo("Hợp");
        assertThat(ProposalCard.heat(null, null).label()).isEqualTo("Chưa rõ thời tiết");
        assertThat(ProposalCard.heat(null, null).css()).isEqualTo("warn");
        assertThat(ProposalCard.heat("CHUA_HOP", null).css()).isEqualTo("bad");
    }

    @Test
    void mucChacBaBac() {
        var thu = ProposalCard.light(2, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.");
        assertThat(thu.level()).isEqualTo("THU");
        assertThat(thu.reasons().getFirst()).contains("mới nhắn 2 khách");

        var canYYit = ProposalCard.light(12, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.");
        assertThat(canYYit.level()).isEqualTo("CAN_DE_Y");
        assertThat(canYYit.reasons()).anyMatch(r -> r.contains("dưới 20"));

        var canYHaTin = ProposalCard.light(50, 40, 40, true, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.");
        assertThat(canYHaTin.level()).isEqualTo("CAN_DE_Y");
        assertThat(canYHaTin.reasons()).anyMatch(r -> r.contains("hạ độ tin cậy"));

        var canYThieuKhach = ProposalCard.light(50, 8, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.");
        assertThat(canYThieuKhach.level()).isEqualTo("CAN_DE_Y");
        assertThat(canYThieuKhach.reasons()).anyMatch(r -> r.contains("chỉ còn 8 khách khớp"));

        var chac = ProposalCard.light(50, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.");
        assertThat(chac.level()).isEqualTo("CHAC");
        assertThat(chac.css()).isEqualTo("ok");
    }

    @Test
    void tiLeNhanLoiCaoHaXuongCanDeY() {
        // 50 khách đã nhắn, 20 không nhắn được (40%): đèn từ Chắc xuống Cần để ý kèm lý do
        var high = ProposalCard.light(50, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.", new FailureStats.AreaRate(50, 20));
        assertThat(high.level()).isEqualTo("CAN_DE_Y");
        assertThat(high.reasons()).anyMatch(r -> r.contains("40%") && r.contains("không nhận được tin"));
        // dưới 30% thì vẫn Chắc
        assertThat(ProposalCard.light(50, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.", new FailureStats.AreaRate(50, 10)).level()).isEqualTo("CHAC");
        // dưới 10 khách đã thử thì tỉ lệ còn nhiễu, không tính
        assertThat(ProposalCard.light(50, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.", new FailureStats.AreaRate(8, 6)).level()).isEqualTo("CHAC");
        // chưa có số liệu lỗi (null) thì y như trước
        assertThat(ProposalCard.light(50, 40, 40, false, "HOP", "Hợp: nóng cảm nhận khoảng 33°C.", null).level()).isEqualTo("CHAC");
    }
}
