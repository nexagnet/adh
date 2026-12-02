package vn.shop.crm.zalo;

import org.springframework.stereotype.Component;

/**
 * Làn gửi thực hiện yêu cầu thả tim mà làn hiểu để lại (ADR-0003 mục 6), tối đa một mỗi nhịp và không bao giờ làm lại. Mọi chốt của việc thả
 * tim vẫn ở {@link ZaloReactionSender}. Khách đã từ chối hay bị tạm dừng sau khi yêu cầu được ghi thì bỏ.
 */
@Component
public class ZaloHeartQueue implements ZaloTickHook {

    private final ZaloInboundStore store;
    private final ZaloReactionSender reactions;

    public ZaloHeartQueue(ZaloInboundStore store, ZaloReactionSender reactions) {
        this.store = store;
        this.reactions = reactions;
    }

    @Override
    public void tick() {
        store.takeHeart()
                .filter(h -> h.uid() != null && !"CANCELLED".equals(h.invitationStatus()))
                .ifPresent(h -> reactions.react(h.invitationId(), h.seq(), h.uid()));
    }
}
