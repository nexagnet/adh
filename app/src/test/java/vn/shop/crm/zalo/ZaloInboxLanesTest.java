package vn.shop.crm.zalo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Ba làn, bước 6 (ADR-0003 mục 3 và 7): tài khoản này không chờ tài khoản kia, không chạy chồng chính nó, lỗi không làm chết lịch. */
class ZaloInboxLanesTest {

    private final ZaloInboxService inbox = mock(ZaloInboxService.class);
    private final ZaloAccountRegistry accounts = mock(ZaloAccountRegistry.class);
    private final ZaloInboxLanes lanes = new ZaloInboxLanes(inbox, accounts, new ZaloRestoreFence(false), 0, 3000, 3000);

    @AfterEach
    void stop() {
        lanes.stop();
    }

    private static void waitFor(CompletableFuture<?> f) throws Exception {
        f.get(10, TimeUnit.SECONDS);
    }

    @Test
    void cauNoiChamCuaMotTaiKhoanKhongLamTaiKhoanKiaCho() throws Exception {
        when(accounts.active()).thenReturn(List.of(1L, 2L));
        when(inbox.reading()).thenReturn(true);
        CountDownLatch thaRa = new CountDownLatch(1);
        CountDownLatch chamBatDau = new CountDownLatch(1);
        AtomicInteger cham = new AtomicInteger();
        AtomicInteger nhanh = new AtomicInteger();
        doAnswer(call -> {
            if (ZaloAccountContext.current() == 1L) {
                cham.incrementAndGet();
                chamBatDau.countDown();
                thaRa.await(30, TimeUnit.SECONDS);
            } else {
                nhanh.incrementAndGet();
            }
            return 0;
        }).when(inbox).pull();

        List<CompletableFuture<Void>> lanMot = lanes.readAll();
        assertThat(lanMot).hasSize(2);
        waitFor(lanMot.get(1));
        // Máy chậm (CI) có thể chưa kịp chạy luồng của tài khoản 1: chờ nó thật sự bắt đầu đọc dở rồi mới giao đợt hai.
        assertThat(chamBatDau.await(10, TimeUnit.SECONDS)).isTrue();
        List<CompletableFuture<Void>> lanHai = lanes.readAll(); // tài khoản 1 còn đọc dở: chỉ giao tài khoản 2

        assertThat(lanHai).hasSize(1);
        waitFor(lanHai.getFirst());
        assertThat(nhanh).hasValue(2);
        assertThat(cham).hasValue(1);

        thaRa.countDown();
        waitFor(lanMot.getFirst());
        assertThat(lanes.readAll()).hasSize(2);
    }

    @Test
    void motLanDocLoiThiLanSauVanDocTiep() throws Exception {
        when(accounts.active()).thenReturn(List.of(1L));
        when(inbox.reading()).thenReturn(true);
        doAnswer(call -> {
            throw new IllegalStateException("giả lập lỗi");
        }).when(inbox).pull();

        waitFor(lanes.readAll().getFirst());

        assertThat(lanes.readAll()).hasSize(1);
    }

    @Test
    void docTatThiKhongGiaoViecNao() {
        when(accounts.active()).thenReturn(List.of(1L));
        when(inbox.reading()).thenReturn(false);

        assertThat(lanes.readAll()).isEmpty();
    }
}
