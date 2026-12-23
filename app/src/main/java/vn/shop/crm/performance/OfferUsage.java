package vn.shop.crm.performance;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.GroupOffer;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.inbox.ReplyInfo;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.zalo.ZaloGroupSettings;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Những nơi đang nhắc tới mức ưu đãi (CHỈ ĐỌC): nơi nào đi theo mức chung, nơi nào ghi cứng con số nên không tự đổi. Đổi mức chung mà có chiến dịch
 * chưa lưu trữ dùng {@code {uu_dai}} thì phải xác nhận, để tin đã duyệt không đổi chữ mà người duyệt không biết.
 */
@Service
public class OfferUsage {

    private static final Pattern PERCENT = Pattern.compile("(\\d{1,3}(?:[.,]\\d{1,2})?)\\s*%");
    private static final Pattern FREE_SHIP = Pattern.compile("(?iu)miễn\\s+(?:phí\\s+)?(?:ship|vận chuyển)|free\\s*ship");

    /** @param status câu nói rõ nơi này có tự đổi không; {@code warn} là đang nói khác mức chung */
    public record Place(String name, String status, boolean follows, boolean warn) {
    }

    private record CampaignText(long id, String name, String template, String friendAsk) {
        boolean follows() {
            return GroupOffer.usesSlot(template) || GroupOffer.usesSlot(friendAsk);
        }
    }

    private final JdbcClient jdbc;
    private final GroupOffer offer;
    private final InviteService invites;
    private final ZaloGroupSettings groupSettings;
    private final ReplyInfo info;

    public OfferUsage(JdbcClient jdbc, GroupOffer offer, InviteService invites, ZaloGroupSettings groupSettings, ReplyInfo info) {
        this.jdbc = jdbc;
        this.offer = offer;
        this.invites = invites;
        this.groupSettings = groupSettings;
        this.info = info;
    }

    public List<Place> places() {
        BigDecimal percent = offer.discountPercent();
        boolean freeShip = offer.freeShip();
        List<Place> out = new ArrayList<>();
        out.add(place("Tin mời mặc định (cho chiến dịch mới)", invites.defaultTemplate(), percent, freeShip));
        out.add(place("Tin chào đầu nhóm", groupSettings.welcomeTemplate(), percent, freeShip));
        out.add(place("Bảng thông tin của trợ lý AI", info.rawText(), percent, freeShip));
        for (CampaignText c : campaigns()) {
            String text = c.template() + "\n" + (c.friendAsk() == null ? "" : c.friendAsk());
            out.add(place("Chiến dịch \"" + c.name() + "\"", text, percent, freeShip));
        }
        return out;
    }

    /** Tên các chiến dịch chưa lưu trữ mà tin sẽ đổi chữ khi đổi mức chung. */
    public List<String> followingCampaigns() {
        return campaigns().stream().filter(CampaignText::follows).map(CampaignText::name).toList();
    }

    /** Chặn việc đổi mức khi còn chiến dịch dùng mức chung mà người lưu chưa tick xác nhận. Không đổi câu chữ thì không hỏi. */
    public void requireConfirmed(BigDecimal percent, boolean freeShip, boolean confirmed) {
        if (confirmed || GroupOffer.phrase(percent, freeShip).equals(offer.phrase())) {
            return;
        }
        List<String> names = followingCampaigns();
        if (!names.isEmpty()) {
            throw new ImportException("Chưa lưu. Đổi mức ưu đãi sẽ đổi luôn tin mời của " + names.size() + " chiến dịch: " + String.join(", ", names)
                    + ". Hãy tick ô xác nhận rồi lưu lại.");
        }
    }

    private List<CampaignText> campaigns() {
        return jdbc.sql("SELECT id, name, message_template, friend_ask_template FROM invitation_campaign WHERE archived_at IS NULL ORDER BY id DESC")
                .query((rs, n) -> new CampaignText(rs.getLong("id"), rs.getString("name"), rs.getString("message_template"),
                        rs.getString("friend_ask_template"))).list();
    }

    static Place place(String name, String text, BigDecimal percent, boolean freeShip) {
        TreeSet<BigDecimal> fixed = new TreeSet<>();
        Matcher m = PERCENT.matcher(text);
        while (m.find()) {
            fixed.add(new BigDecimal(m.group(1).replace(',', '.')));
        }
        boolean wrongShip = !freeShip && FREE_SHIP.matcher(text).find();
        boolean slot = GroupOffer.usesSlot(text);
        if (!fixed.isEmpty()) {
            boolean differs = fixed.stream().anyMatch(v -> v.compareTo(percent) != 0);
            String numbers = String.join(", ", fixed.stream().map(v -> GroupOffer.percentText(v) + "%").toList());
            return new Place(name, "Ghi cứng " + numbers + ", không tự đổi theo mức chung" + (differs ? "; đang khác mức chung" : "")
                    + (wrongShip ? "; vẫn nói miễn ship" : ""), slot, differs || wrongShip);
        }
        if (wrongShip) {
            return new Place(name, "Vẫn nói miễn ship trong khi mức chung không miễn ship", slot, true);
        }
        return new Place(name, slot ? "Tự đổi theo mức chung" : "Không nêu con số", slot, false);
    }
}
