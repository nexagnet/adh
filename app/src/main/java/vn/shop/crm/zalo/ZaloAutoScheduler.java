package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

import java.util.List;

/** Nhịp định kỳ của bộ nối. Chỉ tồn tại khi bật {@code app.zalo.auto.enabled}; nấc OFF thì mỗi nhịp không làm gì. */
@Component
@ConditionalOnProperty(prefix = "app.zalo.auto", name = "enabled", havingValue = "true")
public class ZaloAutoScheduler {

    private static final Logger log = LoggerFactory.getLogger(ZaloAutoScheduler.class);

    private final ZaloAutoService service;
    private final ZaloInviteSender sender;
    private final ObjectProvider<ZaloTickHook> hooks;
    private final ZaloAccountRegistry accounts;
    private final ZaloRestoreFence restoreFence;
    private final ZaloInboxService inbox;

    public ZaloAutoScheduler(ZaloAutoService service, ZaloInviteSender sender, ObjectProvider<ZaloTickHook> hooks,
                             ZaloAccountRegistry accounts, ZaloRestoreFence restoreFence, ZaloInboxService inbox) {
        this.inbox = inbox;
        this.service = service;
        this.sender = sender;
        this.hooks = hooks;
        this.accounts = accounts;
        this.restoreFence = restoreFence;
    }

    @Scheduled(initialDelayString = "${app.zalo.auto.initial-delay-millis:30000}",
            fixedDelayString = "${app.zalo.auto.tick-millis:30000}")
    void tick() {
        if (restoreFence.locked()) {
            return;
        }
        List<Long> active = accounts.active();
        if (active.size() <= 1) {
            active.forEach(id -> runTick(id, null));
            return;
        }
        // Kiểm tra tất cả cầu nối trước khi tài khoản đầu tiên có thể ghi lên Zalo.
        List<AccountStatus> observed = active.stream()
                .map(id -> new AccountStatus(id, probe(id))).toList();
        if (observed.stream().noneMatch(status -> status.bridge() == null)) {
            observed.forEach(status -> runTick(status.account(), status.bridge()));
        }
    }

    private record AccountStatus(long account, ZaloGateway.Status bridge) {
    }

    private ZaloGateway.Status probe(long id) {
        try {
            return ZaloAccountContext.call(id, service::probeBeforeTick);
        } catch (RuntimeException e) {
            log.warn("Không kiểm tra được trạng thái Zalo của tài khoản {}: {}", id, e.getClass().getSimpleName());
            return null;
        }
    }

    private void runTick(long id, ZaloGateway.Status status) {
        try {
            ZaloAccountContext.run(id, () -> tickOne(status));
        } catch (RuntimeException e) {
            log.warn("Bộ nối Zalo tài khoản {} gặp lỗi ở nhịp này: {}", id, e.getClass().getSimpleName());
        }
    }

    /**
     * Một nhịp của một tài khoản. Cuối nhịp ghi một dòng {@code DO_NHIP} thời gian từng phần (ADR-0003 mục 10 bước 1), kể cả khi một phần lỗi.
     * Dòng đo chỉ có số tài khoản nội bộ, tên lớp và mili giây.
     */
    private void tickOne(ZaloGateway.Status status) {
        long start = System.nanoTime();
        StringBuilder parts = new StringBuilder();
        try {
            try {
                // Kéo và LƯU tin khách trước mọi việc gửi (ADR-0003 mục 5.2); việc hiểu tin vẫn là một hook bên dưới.
                timed(parts, "keo_tin", inbox::pull);
            } catch (RuntimeException e) {
                log.warn("Bộ nối Zalo gặp lỗi khi đọc tin: {}", e.getClass().getSimpleName());
            }
            timed(parts, "nghe_them_nhom", () -> service.tick(status)); // nghe kết bạn, thêm tối đa một người vào nhóm
            try {
                timed(parts, "tu_gui", sender::step); // tự gửi tối đa một tin của chiến dịch thật (tắt thì không làm gì)
            } catch (RuntimeException e) {
                log.warn("Bộ nối Zalo gặp lỗi khi tự gửi tin: {}", e.getClass().getSimpleName());
            }
            hooks.orderedStream().forEach(h -> {
                try {
                    timed(parts, ClassUtils.getUserClass(h).getSimpleName(), h::tick);
                } catch (RuntimeException e) {
                    log.warn("Bước chạy thử gặp lỗi: {}", e.getClass().getSimpleName());
                }
            });
        } finally {
            log.info("DO_NHIP account={} tong_ms={}{}", ZaloAccountContext.current(), millisSince(start), parts);
        }
    }

    private static void timed(StringBuilder parts, String name, Runnable work) {
        long start = System.nanoTime();
        try {
            work.run();
        } finally {
            parts.append(' ').append(name).append("_ms=").append(millisSince(start));
        }
    }

    private static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
