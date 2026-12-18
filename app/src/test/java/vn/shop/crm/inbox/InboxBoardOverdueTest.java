package vn.shop.crm.inbox;

import org.junit.jupiter.api.Test;
import vn.shop.crm.zalo.ZaloInboundStore;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Rà soát 15/12/2026, việc 2: việc cần người thật mở quá 24 giờ có dấu "Quá 24 giờ" ở danh sách việc. */
class InboxBoardOverdueTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 18, 9, 0);

    private static InboxBoard.Board board(ZaloInboundStore.Stuck... stuck) {
        return new InboxBoard.Board(List.of(), List.of(stuck), List.of(), List.of(), List.of(), Map.of(), List.of());
    }

    @Test
    void viecMoQua24GioCoDauQuaHan() {
        var board = new InboxBoard(null, null, null, null, null, null);
        var rows = board.waiting(board(
                new ZaloInboundStore.Stuck(1, 1, "Khách A", 2, NOW.minusHours(25)),
                new ZaloInboundStore.Stuck(2, 1, "Khách B", 1, NOW.minusHours(3))), NOW);

        var a = rows.stream().filter(w -> w.customerId() == 1).findFirst().orElseThrow();
        var b = rows.stream().filter(w -> w.customerId() == 2).findFirst().orElseThrow();
        assertThat(a.overdue()).isTrue();
        assertThat(a.since()).isEqualTo(NOW.minusHours(25));
        assertThat(a.tags()).extracting(InboxBoard.Tag::text).contains("Quá 24 giờ");
        assertThat(b.overdue()).isFalse();
        assertThat(b.tags()).extracting(InboxBoard.Tag::text).doesNotContain("Quá 24 giờ");
    }
}
