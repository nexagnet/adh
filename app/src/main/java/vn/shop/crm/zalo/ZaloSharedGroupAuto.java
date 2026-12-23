package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.geo.VnGeo;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.safety.TestMode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Tự bật dùng chung nhóm Zalo KHI CÓ KHÁCH ĐANG CHỜ (người dùng chốt 15/12/2026). Tắt mặc định, bật bằng một công tắc ở trang Nhóm Zalo
 * (cần thêm công tắc dùng chung của hệ thống). Chỉ là lớp ĐIỀU PHỐI mỏng: mọi bước nặng vẫn là {@link ZaloSharedGroupJoin} (tham gia qua link,
 * đối chiếu hai phiên, lưu quyền, bật nhóm) và {@link ZaloSharedGroupGrants}; lớp này không tự có đường gọi Zalo nào khác, nên muốn đổi kiến trúc
 * backend sau này chỉ cần thay lớp này.
 *
 * <p>Mỗi nhịp (mặc định 10 phút một lần) tối đa MỘT việc, theo thứ tự:
 * <ol>
 *   <li><b>Xác minh lại</b> quyền sắp hết hạn 7 ngày của nhóm đang bật dùng chung: chỉ ĐỌC trạng thái hai phiên rồi ghi lại quyền
 *       ({@link ZaloSharedGroupGrants#approve}); không bao giờ tham gia nhóm lại.</li>
 *   <li><b>Cho tài khoản phụ vào một nhóm</b> của tài khoản phụ khác qua link, CHỈ KHI tài khoản đó có khách đã kết bạn đang chờ mà không có nhóm hợp
 *       khu vực nào (của mình hoặc đã được cấp quyền), còn nhóm của chủ khác hợp khu vực và còn chỗ. Việc còn lại (đối chiếu, duyệt, bật) là
 *       của {@link ZaloSharedGroupJoin} với cờ tự bật.</li>
 * </ol>
 *
 * <p>Giữ nguyên mọi chốt an toàn: khung giờ gửi, chế độ chạy thật, cầu dao và "Tạm dừng tất cả", khóa phục hồi, khoảng nghỉ cố định (không ngẫu
 * nhiên), trần số lần vào nhóm mỗi ngày. KHÔNG bao giờ động vào nhóm mà người đã thu hồi hoặc đã tắt dùng chung bằng tay (đã có dòng quyền), và
 * không thử lại cùng một cặp nhóm và tài khoản trong 24 giờ (tối đa 3 lần). Không ghi tên khách, số điện thoại hay mã Zalo vào nhật ký.
 */
@Service
public class ZaloSharedGroupAuto {
    private static final Logger log = LoggerFactory.getLogger(ZaloSharedGroupAuto.class);

    /** Người ghi trên dòng quyền và lượt tham gia do hệ thống tự làm. */
    public static final String ACTOR = "he-thong-tu-bat";
    public static final String ENABLED_KEY = "zalo.shared.auto.enabled";
    static final String LAST_KEY = "zalo.shared.auto.last";
    static final String LAST_JOIN_KEY = "zalo.shared.auto.last_join_at";
    static final String DAY_KEY = "zalo.shared.auto.day";
    static final String PAIR_KEY = "zalo.shared.auto.at.";
    /** Tối đa số lần tự cho tài khoản vào nhóm qua link mỗi ngày (mọi tài khoản cộng lại). */
    public static final int DAILY_JOINS = 3;
    /** Khoảng nghỉ cố định giữa hai lần tự vào nhóm. */
    public static final long GAP_SECONDS = 30 * 60L;
    /** Không thử lại một cặp nhóm và tài khoản trong thời gian này. */
    static final long PAIR_COOLDOWN_SECONDS = 24 * 3600L;
    static final int MAX_JOIN_ATTEMPTS = 3;
    /** Xác minh lại khi quyền đã quá số ngày này (hạn dùng của quyền là 7 ngày). */
    static final int REFRESH_AFTER_DAYS = 5;
    static final long REFRESH_COOLDOWN_SECONDS = 6 * 3600L;

    public enum Step { OFF, NOT_DUE, NOTHING, REFRESHED, JOINED, FAILED }

    public record Status(boolean on, boolean systemOn, String last, int joinsToday) {
    }

    private record Pair(long groupId, long accountId) {
    }

    private final AppSettings settings;
    private final JdbcClient jdbc;
    private final GroupService groups;
    private final ZaloSharedGroupGrants grants;
    private final ZaloSharedGroupJoin joins;
    private final ZaloAccountRegistry accounts;
    private final ZaloAutoSettings auto;
    private final ZaloRestoreFence fence;
    private final TestMode mode;
    private final Clock clock;

    ZaloSharedGroupAuto(AppSettings settings, JdbcClient jdbc, GroupService groups, ZaloSharedGroupGrants grants,
                        ZaloSharedGroupJoin joins, ZaloAccountRegistry accounts, ZaloAutoSettings auto,
                        ZaloRestoreFence fence, TestMode mode, Clock clock) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.groups = groups;
        this.grants = grants;
        this.joins = joins;
        this.accounts = accounts;
        this.auto = auto;
        this.fence = fence;
        this.mode = mode;
        this.clock = clock;
    }

    // ---------- công tắc và trạng thái (cho trang Nhóm Zalo) ----------

    public boolean enabled() {
        return settings.flag(ENABLED_KEY);
    }

    public void setEnabled(boolean on, String by) {
        if (on && !grants.enabled()) {
            throw new ImportException("Bật tính năng dùng chung nhóm ở cấp hệ thống trước (APP_ZALO_SHARED_GROUPS_ENABLED).");
        }
        settings.set(ENABLED_KEY, Boolean.toString(on), by);
    }

    public Status status() {
        return new Status(enabled(), grants.enabled(), settings.get(LAST_KEY).orElse(""), joinsToday());
    }

    // ---------- nhịp chạy ----------

    @Scheduled(initialDelayString = "${app.zalo.shared-groups.auto-delay-ms:120000}",
            fixedDelayString = "${app.zalo.shared-groups.auto-delay-ms:600000}")
    void tick() {
        try {
            ZaloAccountContext.run(ZaloAccountContext.DEFAULT_ACCOUNT, this::step);
        } catch (RuntimeException e) {
            log.warn("Tự bật dùng chung nhóm gặp lỗi: {}", e.getClass().getSimpleName());
        }
    }

    /** Một nhịp: tối đa một việc. Trả bước đã làm (để test và trang quản trị). */
    public synchronized Step step() {
        if (!grants.enabled() || !enabled()) {
            return Step.OFF;
        }
        if (fence.locked() || settings.paused() || !auto.inWindow()) {
            return Step.NOT_DUE;
        }
        Optional<Step> refreshed = refreshOne();
        if (refreshed.isPresent()) {
            return refreshed.get();
        }
        return joinOne();
    }

    // ---------- 1. xác minh lại quyền sắp hết hạn (chỉ đọc) ----------

    private Optional<Step> refreshOne() {
        record Due(long groupId, long accountId, String bridgeGroupId) {
        }
        List<Due> due = jdbc.sql("""
                        SELECT a.group_id, a.account_id, a.bridge_group_id
                        FROM zalo_group_add_grant a JOIN zalo_group g ON g.id = a.group_id
                        WHERE a.state = 'APPROVED' AND g.shared_add_enabled
                          AND a.verified_at < now() - make_interval(days => :days)
                          AND NOT EXISTS (SELECT 1 FROM zalo_shared_group_join j WHERE j.group_id = a.group_id
                                          AND j.account_id = a.account_id AND j.state IN ('DISPATCHED', 'PENDING', 'UNKNOWN'))
                        ORDER BY a.verified_at, a.group_id LIMIT 20""")
                .param("days", REFRESH_AFTER_DAYS)
                .query((rs, i) -> new Due(rs.getLong(1), rs.getLong(2), rs.getString(3))).list();
        for (Due d : due) {
            var owner = groups.find(d.groupId());
            if (owner.isEmpty() || !usable(d.accountId()) || !usable(owner.get().accountId())
                    || cooling(new Pair(d.groupId(), d.accountId()), REFRESH_COOLDOWN_SECONDS)) {
                continue;
            }
            markPair(new Pair(d.groupId(), d.accountId())); // ghi TRƯỚC khi gọi
            try {
                grants.approve(d.groupId(), d.accountId(), d.bridgeGroupId(), ACTOR);
                remember("Đã xác minh lại quyền dùng chung nhóm " + owner.get().name() + " cho tài khoản phụ " + d.accountId() + ".");
                return Optional.of(Step.REFRESHED);
            } catch (ImportException e) {
                remember("Chưa xác minh lại được nhóm " + owner.get().name() + ": " + e.getMessage());
                return Optional.of(Step.FAILED);
            }
        }
        return Optional.empty();
    }

    // ---------- 2. cho tài khoản vào nhóm khi có khách chờ ----------

    private Step joinOne() {
        if (joinsToday() >= DAILY_JOINS || !gapPassed()) {
            return Step.NOT_DUE;
        }
        var all = groups.list();
        Set<Long> duplicated = duplicatedIds(all);
        Map<Pair, String> pairs = pairStates();
        for (long actor : accounts.active()) {
            if (!usable(actor) || !ZaloAccountContext.call(actor, mode::live)) {
                continue;
            }
            Set<Long> reachable = new HashSet<>();
            all.stream().filter(g -> g.accountId() == actor).forEach(g -> reachable.add(g.id()));
            grants.eligibleGrants(actor).forEach(g -> reachable.add(g.groupId()));
            var usableGroups = all.stream().filter(g -> reachable.contains(g.id())).toList();
            var candidates = all.stream()
                    .filter(g -> g.accountId() != actor && g.status() == GroupStatus.OPEN && g.hasLink() && g.hasZaloId())
                    .filter(g -> !duplicated.contains(g.id()) && usable(g.accountId()))
                    .filter(g -> canTry(new Pair(g.id(), actor), pairs.get(new Pair(g.id(), actor))))
                    .toList();
            if (candidates.isEmpty()) {
                continue;
            }
            for (String provinceCode : waitingProvinces(actor)) {
                var province = VnGeo.byCode(provinceCode).orElse(null);
                if (province == null || groups.pickGroup(usableGroups, province).isPresent()) {
                    continue; // khách tỉnh này đã có nhóm hợp: không cần dùng chung
                }
                var pick = groups.pickGroup(candidates, province, false, 2); // cùng tỉnh, vùng hoặc miền; không lấy nhóm chung
                if (pick.isPresent()) {
                    return startJoin(pick.get(), actor);
                }
            }
        }
        return Step.NOTHING;
    }

    private Step startJoin(GroupService.Group group, long actor) {
        var pair = new Pair(group.id(), actor);
        markPair(pair);
        markJoin(); // ghi TRƯỚC khi gọi Zalo: lỗi hay sập giữa chừng cũng không bị lặp ngay
        try {
            joins.start(group.id(), actor, true, ACTOR);
            remember("Tài khoản phụ " + actor + " được cho vào nhóm " + group.name() + " để thêm khách đang chờ; đang xác minh.");
            return Step.JOINED;
        } catch (ImportException e) {
            remember("Chưa cho tài khoản phụ " + actor + " vào nhóm " + group.name() + ": " + e.getMessage());
            return Step.FAILED;
        }
    }

    /** Tỉnh có khách đã kết bạn với tài khoản này mà chưa có nhóm (giống cách trang Nhóm Zalo đếm khách chờ), nhiều khách trước. */
    private List<String> waitingProvinces(long actor) {
        return jdbc.sql("""
                        SELECT c.province FROM invitation i JOIN customer c ON c.id = i.customer_id
                        JOIN invitation_campaign k ON k.id = i.campaign_id
                        WHERE i.status = 'FRIENDED' AND i.account_id = :actor AND i.group_id IS NULL AND k.pinned_group_id IS NULL
                          AND (i.reserved_group_id IS NULL OR i.reserved_until <= now()) AND c.province IS NOT NULL
                        GROUP BY c.province ORDER BY count(*) DESC, c.province""")
                .param("actor", actor).query(String.class).list();
    }

    // ---------- điều kiện từng cặp nhóm và tài khoản ----------

    /** Trạng thái đã có của cặp: GRANT (có dòng quyền, bất kỳ trạng thái) hoặc trạng thái lượt tham gia kèm số lần. */
    private Map<Pair, String> pairStates() {
        Map<Pair, String> out = new HashMap<>();
        jdbc.sql("SELECT j.group_id, j.account_id, j.state, j.attempt FROM zalo_shared_group_join j")
                .query((rs, i) -> Map.entry(new Pair(rs.getLong(1), rs.getLong(2)), rs.getString(3) + ":" + rs.getLong(4))).list()
                .forEach(e -> out.put(e.getKey(), e.getValue()));
        jdbc.sql("SELECT group_id, account_id FROM zalo_group_add_grant")
                .query((rs, i) -> new Pair(rs.getLong(1), rs.getLong(2))).list()
                .forEach(p -> out.put(p, "GRANT"));
        return out;
    }

    /**
     * Cặp mới hoàn toàn thì được thử. Đã có dòng quyền thì KHÔNG (người đã thu hồi hoặc tắt, hoặc quyền đã có: việc xác minh lại là của bước 1).
     * Đang có lượt chưa xong thì không. Lượt đã thất bại/đổi thông tin thì thử lại sau 24 giờ, tối đa {@link #MAX_JOIN_ATTEMPTS} lần.
     */
    private boolean canTry(Pair pair, String state) {
        if (state != null) {
            if ("GRANT".equals(state)) {
                return false;
            }
            String[] parts = state.split(":");
            if (!Set.of("NOT_DISPATCHED", "CHANGED").contains(parts[0]) || Long.parseLong(parts[1]) >= MAX_JOIN_ATTEMPTS) {
                return false;
            }
        }
        return !cooling(pair, PAIR_COOLDOWN_SECONDS);
    }

    private static Set<Long> duplicatedIds(List<GroupService.Group> all) {
        Set<Long> out = new HashSet<>();
        for (var a : all) {
            for (var b : all) {
                if (a.id() < b.id() && (a.name().equalsIgnoreCase(b.name())
                        || (a.hasLink() && b.hasLink() && a.inviteLink().equals(b.inviteLink())))) {
                    out.add(a.id());
                    out.add(b.id());
                }
            }
        }
        return out;
    }

    /** Tài khoản đang chạy, mức tự gửi không tắt và cầu dao không ngắt (bất kỳ một trong hai tài khoản có vấn đề thì không đụng tới). */
    private boolean usable(long account) {
        return accounts.active().contains(account)
                && ZaloAccountContext.call(account, () -> auto.effectiveMode() != ZaloMode.OFF);
    }

    // ---------- sổ ghi nhận nhỏ (app_setting, không migration) ----------

    private boolean cooling(Pair pair, long seconds) {
        return settings.get(PAIR_KEY + pair.groupId() + "." + pair.accountId()).map(v -> {
            try {
                return clock.instant().isBefore(Instant.ofEpochSecond(Long.parseLong(v.strip())).plusSeconds(seconds));
            } catch (NumberFormatException e) {
                return false;
            }
        }).orElse(false);
    }

    private void markPair(Pair pair) {
        settings.set(PAIR_KEY + pair.groupId() + "." + pair.accountId(), Long.toString(clock.instant().getEpochSecond()), ACTOR);
    }

    private boolean gapPassed() {
        return settings.get(LAST_JOIN_KEY).map(v -> {
            try {
                return !clock.instant().isBefore(Instant.ofEpochSecond(Long.parseLong(v.strip())).plusSeconds(GAP_SECONDS));
            } catch (NumberFormatException e) {
                return true;
            }
        }).orElse(true);
    }

    private String today() {
        return LocalDate.now(clock).toString();
    }

    int joinsToday() {
        return settings.get(DAY_KEY).map(v -> v.startsWith(today() + ":") ? Integer.parseInt(v.substring(v.indexOf(':') + 1)) : 0).orElse(0);
    }

    private void markJoin() {
        settings.set(DAY_KEY, today() + ":" + (joinsToday() + 1), ACTOR);
        settings.set(LAST_JOIN_KEY, Long.toString(clock.instant().getEpochSecond()), ACTOR);
    }

    private void remember(String text) {
        String stamp = OffsetDateTime.ofInstant(clock.instant(), clock.getZone()).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm"));
        settings.set(LAST_KEY, stamp + " · " + text, ACTOR);
    }
}
