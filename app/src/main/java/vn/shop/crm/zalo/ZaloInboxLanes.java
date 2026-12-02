package vn.shop.crm.zalo;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Làn đọc và làn hiểu (ADR-0003 mục 2, 3 và 4), chạy riêng khỏi nhịp gửi của {@link ZaloAutoScheduler} để một lệnh gửi treo không làm tin
 * khách nằm chờ. Làn đọc: mỗi vài giây kéo và lưu tin của từng tài khoản; tài khoản này không chờ tài khoản kia và không chạy chồng chính nó.
 * Làn hiểu: một luồng, xử lý tin đã lưu. Hai làn KHÔNG ghi gì lên Zalo.
 *
 * <p>Dùng luồng riêng, cố ý KHÔNG khai báo bean {@code TaskScheduler}: bean đó sẽ thay bộ hẹn giờ mặc định của mọi {@code @Scheduled}.
 */
@Component
@ConditionalOnProperty(prefix = "app.zalo.auto", name = "enabled", havingValue = "true")
public class ZaloInboxLanes {

    private static final Logger log = LoggerFactory.getLogger(ZaloInboxLanes.class);

    private final ZaloInboxService inbox;
    private final ZaloAccountRegistry accounts;
    private final ZaloRestoreFence restoreFence;
    private final long initialDelayMillis;
    private final long readMillis;
    private final long understandMillis;

    /** Tài khoản đang có một lần đọc chạy dở. */
    private final Set<Long> reading = ConcurrentHashMap.newKeySet();
    /** Việc đang lỗi liên tiếp, để cảnh báo một lần chứ không in lại mỗi vài giây. */
    private final Set<String> failing = ConcurrentHashMap.newKeySet();
    private final ExecutorService readers = Executors.newCachedThreadPool(Thread.ofPlatform().daemon().name("zalo-doc-", 1).factory());
    private final ScheduledExecutorService clock =
            Executors.newScheduledThreadPool(2, Thread.ofPlatform().daemon().name("zalo-lan-", 1).factory());

    public ZaloInboxLanes(ZaloInboxService inbox, ZaloAccountRegistry accounts, ZaloRestoreFence restoreFence,
                          @Value("${app.zalo.auto.initial-delay-millis:30000}") long initialDelayMillis,
                          @Value("${app.zalo.inbox.read-millis:3000}") long readMillis,
                          @Value("${app.zalo.inbox.understand-millis:3000}") long understandMillis) {
        this.inbox = inbox;
        this.accounts = accounts;
        this.restoreFence = restoreFence;
        this.initialDelayMillis = initialDelayMillis;
        this.readMillis = readMillis;
        this.understandMillis = understandMillis;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        clock.scheduleWithFixedDelay(() -> safely("hẹn đọc", this::readAll), initialDelayMillis, readMillis, TimeUnit.MILLISECONDS);
        clock.scheduleWithFixedDelay(() -> safely("hẹn hiểu", this::understandAll), initialDelayMillis, understandMillis,
                TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        clock.shutdownNow();
        readers.shutdown();
        try {
            if (!readers.awaitTermination(5, TimeUnit.SECONDS)) {
                readers.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Giao mỗi tài khoản một lần đọc, trừ tài khoản còn đang đọc dở. Trả các lần đọc vừa giao (bài test chờ chúng). */
    List<CompletableFuture<Void>> readAll() {
        List<CompletableFuture<Void>> started = new ArrayList<>();
        if (restoreFence.locked() || !inbox.reading()) {
            return started;
        }
        for (long account : accounts.active()) {
            if (reading.add(account)) {
                started.add(CompletableFuture.runAsync(() -> {
                    try {
                        safely("đọc tin của tài khoản " + account, () -> ZaloAccountContext.run(account, inbox::pull));
                    } finally {
                        reading.remove(account);
                    }
                }, readers));
            }
        }
        return started;
    }

    /** Xử lý tin đã lưu của từng tài khoản, lần lượt. */
    void understandAll() {
        if (restoreFence.locked()) {
            return;
        }
        for (long account : accounts.active()) {
            safely("hiểu tin của tài khoản " + account, () -> ZaloAccountContext.run(account, inbox::understand));
        }
    }

    /** Lỗi không được thoát ra ngoài: một tác vụ hẹn giờ ném lỗi sẽ không bao giờ được chạy lại. */
    private void safely(String what, Runnable work) {
        try {
            work.run();
            failing.remove(what);
        } catch (Throwable e) {
            if (failing.add(what)) {
                log.warn("Làn {} gặp lỗi: {}", what, e.getClass().getSimpleName());
            }
        }
    }
}
