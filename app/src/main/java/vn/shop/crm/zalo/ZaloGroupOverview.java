package vn.shop.crm.zalo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.geo.GeoArea;
import vn.shop.crm.geo.Region;
import vn.shop.crm.geo.VnGeo;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dữ liệu CHỈ ĐỌC cho trang Nhóm Zalo: gom nhóm theo vùng, tình trạng dùng chung của từng nhóm, nhóm trùng, khách đang chờ.
 * Không ghi gì, không gọi Zalo; mọi số lấy từ cơ sở dữ liệu hiện có (nhóm, quyền thêm khách, lượt tham gia qua link).
 */
@Service
public class ZaloGroupOverview {
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    /** Mã vùng cho nhóm chung (nhận khách mọi nơi). */
    public static final String COMMON = "CHUNG";

    /** Một tài khoản có (hoặc từng có) quyền thêm khách vào nhóm của tài khoản khác. */
    public record Grantee(long accountId, String accountLabel, String level, String text) {
    }

    /** Tình trạng dùng chung của một nhóm, đủ để người vận hành đọc không cần mở trang chi tiết. */
    public record Sharing(boolean groupOn, String level, String headline, List<Grantee> grantees, boolean needsReconcile) {
    }

    /** Một thẻ nhóm hoàn chỉnh. {@code attention} là các việc cần người xem (rỗng thì nhóm ổn). */
    public record Card(GroupService.Group group, String ownerLabel, int percent, boolean qrNext, Sharing sharing,
                       List<String> duplicates, List<String> attention, String filterText) {
        public boolean needsAttention() {
            return !attention.isEmpty();
        }
    }

    /** Một vùng: các nhóm của vùng, số chỗ, khách đang chờ vùng đó. */
    public record Section(String code, String label, List<Card> cards, int openGroups, int fullGroups, int spotsLeft,
                          long waiting, List<GroupService.Waiting> waitingProvinces) {
        /** Vùng có khách chờ mà không còn chỗ nào: cần mở thêm nhóm. */
        public boolean outOfRoom() {
            return waiting > 0 && spotsLeft <= 0;
        }

        public boolean needsAttention() {
            return outOfRoom() || cards.stream().anyMatch(Card::needsAttention);
        }
    }

    public record Overview(List<Section> sections, boolean systemSharing, int attentionGroups, int sharingOn,
                           int reconcile, int duplicateGroups) {
    }

    private final JdbcClient jdbc;
    private final GroupService groups;
    private final ZaloAccountRegistry accounts;
    private final ZaloSharedGroupGrants grants;

    public ZaloGroupOverview(JdbcClient jdbc, GroupService groups, ZaloAccountRegistry accounts, ZaloSharedGroupGrants grants) {
        this.jdbc = jdbc;
        this.groups = groups;
        this.accounts = accounts;
        this.grants = grants;
    }

    public Overview build() {
        var all = groups.list();
        var next = groups.pickGroup().orElse(null);
        var labels = new HashMap<Long, String>();
        accounts.views().forEach(v -> labels.put(v.id(), v.label()));

        Map<Long, Boolean> sharedFlag = new HashMap<>();
        jdbc.sql("SELECT id, shared_add_enabled FROM zalo_group")
                .query((rs, i) -> Map.entry(rs.getLong(1), rs.getBoolean(2))).list().forEach(e -> sharedFlag.put(e.getKey(), e.getValue()));

        record GrantRow(long groupId, long accountId, String state, OffsetDateTime verifiedAt, boolean expired) {
        }
        Map<Long, List<GrantRow>> grantRows = new HashMap<>();
        jdbc.sql("""
                        SELECT group_id, account_id, state, verified_at, verified_at < now() - interval '7 days' AS expired
                        FROM zalo_group_add_grant ORDER BY group_id, account_id""")
                .query((rs, i) -> new GrantRow(rs.getLong("group_id"), rs.getLong("account_id"), rs.getString("state"),
                        rs.getObject("verified_at", OffsetDateTime.class), rs.getBoolean("expired"))).list()
                .forEach(r -> grantRows.computeIfAbsent(r.groupId(), k -> new ArrayList<>()).add(r));

        record JoinRow(long groupId, long accountId, String state) {
        }
        Map<Long, List<JoinRow>> joinRows = new HashMap<>();
        jdbc.sql("SELECT group_id, account_id, state FROM zalo_shared_group_join ORDER BY group_id, account_id")
                .query((rs, i) -> new JoinRow(rs.getLong("group_id"), rs.getLong("account_id"), rs.getString("state"))).list()
                .forEach(r -> joinRows.computeIfAbsent(r.groupId(), k -> new ArrayList<>()).add(r));

        boolean system = grants.enabled();
        var waitingAll = groups.waitingByProvince();
        var sections = new LinkedHashMap<String, List<Card>>();
        for (Region r : Region.values()) {
            sections.put(r.name(), new ArrayList<>());
        }
        sections.put(COMMON, new ArrayList<>());

        int attention = 0;
        int sharingOn = 0;
        int reconcile = 0;
        int duplicateGroups = 0;
        for (var g : all) {
            String owner = labels.getOrDefault(g.accountId(), "Tài khoản phụ " + g.accountId());
            var dupes = all.stream().filter(o -> o.id() != g.id()
                            && (o.name().equalsIgnoreCase(g.name())
                            || (g.hasLink() && o.hasLink() && o.inviteLink().equals(g.inviteLink()))))
                    .map(GroupService.Group::name).toList();
            boolean on = Boolean.TRUE.equals(sharedFlag.get(g.id()));
            var sharing = sharing(on, system, grantRows.getOrDefault(g.id(), List.of()).stream()
                    .map(r -> grantee(r.accountId(), labels, r.state(), r.verifiedAt(), r.expired())).toList(),
                    joinRows.getOrDefault(g.id(), List.of()).stream().map(JoinRow::state).toList());
            var todo = new ArrayList<String>();
            if (g.status() == GroupStatus.OPEN && !g.hasLink()) {
                todo.add("Chưa có link mời: khách quét mã QR không vào được nhóm này");
            }
            if (g.status() == GroupStatus.OPEN && !g.hasZaloId()) {
                todo.add("Chưa có mã nhóm Zalo để tự thêm khách");
            }
            if (g.needsRecount()) {
                todo.add("Cần đếm lại số khách (quá " + GroupService.RECOUNT_DAYS + " ngày)");
            }
            if (!dupes.isEmpty()) {
                todo.add("Nghi trùng với nhóm: " + String.join(", ", dupes));
                duplicateGroups++;
            }
            if (sharing.needsReconcile()) {
                todo.add("Cần đối chiếu: có lượt tham gia dùng chung chưa rõ kết quả");
                reconcile++;
            }
            if (on) {
                sharingOn++;
            }
            if (!todo.isEmpty()) {
                attention++;
            }
            int percent = g.target() <= 0 ? 0 : (int) Math.max(0, Math.min(100, Math.round(100.0 * g.score() / g.target())));
            String filterText = (g.name() + " " + g.scopeLabel() + " " + owner + " " + (g.note() == null ? "" : g.note())).toLowerCase(Locale.ROOT);
            sections.get(regionKey(g.scope())).add(new Card(g, owner, percent, next != null && next.id() == g.id(), sharing,
                    dupes, List.copyOf(todo), filterText));
        }

        var result = new ArrayList<Section>();
        for (var e : sections.entrySet()) {
            String code = e.getKey();
            String label = COMMON.equals(code) ? "Nhóm chung (nhận khách mọi nơi)" : Region.valueOf(code).label();
            var waiting = waitingAll.stream().filter(w -> COMMON.equals(code)
                    ? w.regionLabel() == null || w.regionLabel().isBlank()
                    : label.equals(w.regionLabel())).toList();
            if (e.getValue().isEmpty() && waiting.isEmpty()) {
                continue;
            }
            int open = (int) e.getValue().stream().filter(c -> c.group().status() == GroupStatus.OPEN && !c.group().full()).count();
            int full = (int) e.getValue().stream().filter(c -> c.group().status() == GroupStatus.OPEN && c.group().full()).count();
            int spots = e.getValue().stream().filter(c -> c.group().status() == GroupStatus.OPEN && c.group().hasLink())
                    .mapToInt(c -> c.group().spotsLeft()).sum();
            result.add(new Section(code, label, List.copyOf(e.getValue()), open, full, spots,
                    waiting.stream().mapToLong(GroupService.Waiting::count).sum(), waiting));
        }
        return new Overview(List.copyOf(result), system, attention, sharingOn, reconcile, duplicateGroups);
    }

    static String regionKey(GeoArea scope) {
        if (scope == null) {
            return COMMON;
        }
        return switch (scope.level()) {
            case REGION -> scope.key();
            case SUBREGION -> vn.shop.crm.geo.SubRegion.valueOf(scope.key()).region().name();
            case PROVINCE -> VnGeo.byCode(scope.key()).map(p -> p.region().name()).orElse(COMMON);
        };
    }

    private Grantee grantee(long account, Map<Long, String> labels, String state, OffsetDateTime verified, boolean expired) {
        String label = labels.getOrDefault(account, "Tài khoản phụ " + account);
        String when = verified == null ? "" : verified.atZoneSameInstant(VN).format(WHEN);
        return switch (state) {
            case "APPROVED" -> expired
                    ? new Grantee(account, label, "warn", "Cần xác minh lại (lần cuối " + when + ", quá 7 ngày)")
                    : new Grantee(account, label, "ok", "Dùng được (xác minh " + when + ")");
            case "SUSPENDED" -> new Grantee(account, label, "warn", "Đã tạm ngưng");
            case "REVOKED" -> new Grantee(account, label, "muted", "Đã thu hồi");
            default -> new Grantee(account, label, "warn", "Cần xác minh lại");
        };
    }

    static Sharing sharing(boolean groupOn, boolean systemOn, List<Grantee> grantees, List<String> joinStates) {
        boolean reconcile = joinStates.stream().anyMatch(s -> "UNKNOWN".equals(s) || "PENDING".equals(s));
        boolean usable = grantees.stream().anyMatch(g -> "ok".equals(g.level()));
        String level;
        String headline;
        if (groupOn && !systemOn) {
            level = "warn";
            headline = "Đã bật cho nhóm này, nhưng tính năng dùng chung đang tắt ở cấp hệ thống";
        } else if (groupOn && usable) {
            level = "ok";
            headline = "Đang dùng chung";
        } else if (groupOn) {
            level = "warn";
            headline = "Đã bật nhưng chưa có tài khoản nào dùng được (cần xác minh lại)";
        } else if (!grantees.isEmpty()) {
            level = "muted";
            headline = "Đang tắt (đã có quyền cho " + grantees.size() + " tài khoản)";
        } else {
            level = "muted";
            headline = "Chưa dùng chung";
        }
        return new Sharing(groupOn, level, headline, grantees, reconcile);
    }
}
