package vn.shop.crm.zalo;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Gom cảnh báo Zalo của MỌI tài khoản phụ cho Tổng quan và Lô nhắn hôm nay. Trước đây chỉ có cảnh báo của tài khoản 1, nên tài khoản 2 dừng
 * mà Tổng quan không hiện gì. Chỉ ĐỌC (dùng trạng thái lần hỏi gần nhất của từng tài khoản), không gọi Zalo, không đổi cầu dao hay hạn mức.
 */
@Component("zaloAlertBoard")
public class ZaloAlertBoard {

    /** Một dòng cảnh báo; {@code account} để dẫn đúng tài khoản ở trang Zalo. */
    public record Item(String level, String text, long account) {
    }

    private final ZaloAutoService service;
    private final ZaloAccountRegistry accounts;

    public ZaloAlertBoard(ZaloAutoService service, ZaloAccountRegistry accounts) {
        this.service = service;
        this.accounts = accounts;
    }

    public List<Item> alerts() {
        var views = accounts.views();
        boolean multi = views.size() > 1;
        List<Item> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        var all = new ArrayList<java.util.Map.Entry<Long, ZaloAutoService.Alert>>();
        Set<Long> reportedBySource = new java.util.HashSet<>();
        for (var v : views) {
            var alert = ZaloAccountContext.call(v.id(), service::alert);
            if (alert.isPresent()) {
                all.add(java.util.Map.entry(v.id(), alert.get()));
                Long source = alert.get().sharedHaltSource();
                if (source != null && source != v.id()) {
                    reportedBySource.add(source);
                }
            }
        }
        for (var e : all) {
            ZaloAutoService.Alert a = e.getValue();
            boolean shared = a.sharedHaltSource() != null;
            // Cầu dao chung đã nói rõ tài khoản nào báo lỗi: chỉ hiện MỘT dòng, bỏ dòng riêng của chính tài khoản báo lỗi.
            if ((!shared || a.sharedHaltSource().equals(e.getKey())) && reportedBySource.contains(e.getKey()) && "bad".equals(a.level())) {
                continue;
            }
            String label = views.stream().filter(v -> v.id() == e.getKey()).findFirst().map(ZaloAccountRegistry.View::label).orElse("");
            String shown = multi && !shared ? label + ": " + a.text() : a.text();
            if (seen.add(shown)) {
                out.add(new Item(a.level(), shown, e.getKey()));
            }
        }
        return out;
    }
}
