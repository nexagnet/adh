package vn.shop.crm.customers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tính lại khách khi cách tính đổi (khách còn ở phiên bản cũ) và khi thời gian trôi làm đơn thành "kẹt".
 * Chạy lúc khởi động và mỗi ngày một lần, vì đơn kẹt đổi trạng thái theo ngày dù không có file mới.
 */
@Component
public class CustomerRefresh implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CustomerRefresh.class);

    private final CustomerService customers;

    public CustomerRefresh(CustomerService customers) {
        this.customers = customers;
    }

    @Override
    public void run(ApplicationArguments args) {
        refresh();
    }

    /** 03:15 sáng giờ Việt Nam hằng ngày. */
    @Scheduled(cron = "0 15 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void daily() {
        refresh();
    }

    /** Chủ cửa hàng đổi cách nhận biết đơn đổi: đơn đổi không tính là lần mua (16/12/2026), nên tính lại mọi khách ngay. */
    @org.springframework.context.event.EventListener
    public void onExchangeMarkersChanged(vn.shop.crm.contact.ExchangeMarkers.Changed event) {
        int n = customers.recalculateAll();
        log.info("Đã tính lại {} số điện thoại sau khi đổi cách nhận biết đơn đổi", n);
    }

    /** Kết quả AI cho tên hàng vừa có hoặc mất tác dụng (loại đơn đổi cách đếm lần mua): tính lại mọi khách sau khi lưu xong. */
    @org.springframework.transaction.event.TransactionalEventListener(fallbackExecution = true)
    public void onGoodsRulesChanged(vn.shop.crm.products.ProductGroupService.GoodsRulesChanged event) {
        int n = customers.recalculateAll();
        log.info("Đã tính lại {} số điện thoại sau khi đổi kết quả AI của tên hàng", n);
    }

    public void refresh() {
        int n = customers.refreshStale();
        if (n > 0) {
            log.info("Đã tính lại phân loại cho {} khách (đổi cách tính hoặc có đơn kẹt)", n);
        }
    }
}
