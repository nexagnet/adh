package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Gọi dịch vụ cầu nối Node (zca-js) qua HTTP nội bộ có khóa chung. Hợp đồng ở {@code docs/ZALO-BRIDGE-API.md}.
 * Chỉ tạo khi bật {@code app.zalo.auto.enabled}. Không bao giờ ghi số điện thoại, tên hay uid vào log.
 *
 * <p>Lỗi theo thứ tự an toàn: không nối được tới cầu nối = {@link Outcome#UNREACHABLE} (chưa chạm Zalo, không dừng);
 * hết giờ chờ lúc đang thêm người = không biết kết quả = {@link Outcome#SYSTEM_ERROR} (thất bại kín, dừng);
 * bất kỳ câu trả lời lạ nào cũng là {@link Outcome#SYSTEM_ERROR}.
 */
public class ZcaBridgeGateway implements ZaloLink {

    private static final Logger log = LoggerFactory.getLogger(ZcaBridgeGateway.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Mã Zalo (người dùng và nhóm) là chuỗi số; không số thì không gọi, để đường dẫn/body không thể bị chèn gì khác. */
    static final Pattern ZALO_ID = Pattern.compile("\\d{1,32}");

    private final HttpClient http;
    private final String base;
    private final String key;
    private final Supplier<String> pinnedTag;
    private final boolean requiresPin;
    private final Supplier<String> primaryTag;
    private final BooleanSupplier writesPaused;
    /** Lần đọc tin gần nhất bị lỗi: làn đọc hỏi mỗi vài giây nên không in lại cảnh báo. */
    private volatile boolean inboundFailing;
    private volatile boolean statusFailing;

    public ZcaBridgeGateway(String bridgeUrl, String bridgeKey) {
        this(bridgeUrl, bridgeKey, () -> null, false);
    }

    ZcaBridgeGateway(String bridgeUrl, String bridgeKey, Supplier<String> pinnedTag, boolean requiresPin) {
        this(bridgeUrl, bridgeKey, pinnedTag, requiresPin, () -> null);
    }

    ZcaBridgeGateway(String bridgeUrl, String bridgeKey, Supplier<String> pinnedTag, boolean requiresPin, Supplier<String> primaryTag) {
        this(bridgeUrl, bridgeKey, pinnedTag, requiresPin, primaryTag, () -> false);
    }

    ZcaBridgeGateway(String bridgeUrl, String bridgeKey, Supplier<String> pinnedTag, boolean requiresPin,
                     Supplier<String> primaryTag, BooleanSupplier writesPaused) {
        this.base = bridgeUrl.endsWith("/") ? bridgeUrl.substring(0, bridgeUrl.length() - 1) : bridgeUrl;
        this.key = bridgeKey;
        this.pinnedTag = pinnedTag;
        this.requiresPin = requiresPin;
        this.primaryTag = primaryTag;
        this.writesPaused = writesPaused;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build();
    }

    // ---------- ZaloGateway: ba việc ----------

    @Override
    public Status status() {
        try {
            JsonNode n = call("GET", "/status", null, 10);
            String expected = pinnedTag.get();
            String actual = text(n, "accountTag");
            if (expected != null && !expected.equals(actual)) {
                return new Status(State.LOGIN_REQUIRED, "ACCOUNT_MISMATCH", false, null, null, null, null);
            }
            statusFailing = false;
            return new Status(state(n.path("state").asString("")), safeTripReason(text(n, "tripReason")),
                    n.hasNonNull("accountOk") ? n.path("accountOk").asBoolean() : null,
                    instant(n, "lastEventAt"), instant(n, "sessionSince"), safeCode(text(n, "detail")), safeCode(text(n, "accountTag")),
                    n.path("friendReconcileAvailable").isBoolean() && n.path("friendReconcileAvailable").asBoolean());
        } catch (Unreachable e) {
            return Status.of(State.UNREACHABLE);
        } catch (Exception e) {
            if (!statusFailing) { // làn đọc hỏi mỗi vài giây: cảnh báo một lần cho mỗi đợt lỗi
                statusFailing = true;
                log.warn("Cầu nối trả trạng thái lạ: {}", e.getClass().getSimpleName());
            }
            return new Status(State.UNREACHABLE, null, null, null, null, "Câu trả lời lạ");
        }
    }

    @Override
    public List<FriendEvent> friendEvents(long afterSeq) {
        try {
            JsonNode n = call("GET", "/events?after=" + Math.max(0, afterSeq), null, 10);
            List<FriendEvent> out = new ArrayList<>();
            for (JsonNode e : n.path("events")) {
                String uid = e.path("uid").asString("");
                long seq = e.path("seq").asLong(-1);
                if (seq < 0 || !ZALO_ID.matcher(uid).matches()) {
                    continue; // sự kiện hỏng: bỏ qua, không đoán
                }
                out.add(new FriendEvent(seq, uid, text(e, "phone"), instant(e, "at") == null ? Instant.now() : instant(e, "at")));
            }
            out.sort(java.util.Comparator.comparingLong(FriendEvent::seq));
            return out;
        } catch (Exception e) {
            log.warn("Không đọc được sự kiện từ cầu nối: {}", e.getClass().getSimpleName());
            return List.of();
        }
    }

    @Override
    public Pull inbound(long afterSeq) {
        try {
            JsonNode n = call("GET", "/inbox?after=" + Math.max(0, afterSeq), null, 10);
            if (!n.path("enabled").asBoolean(false)) {
                return Pull.failed(); // cầu nối đang tắt đọc tin: chưa biết khách có nhắn không
            }
            List<Inbound> out = new ArrayList<>();
            for (JsonNode e : n.path("messages")) {
                String uid = e.path("uid").asString("");
                String media = e.path("media").asString("");
                String text = media.isEmpty() ? e.path("text").asString("") : ZaloInboxReader.Media.textFor(media);
                long seq = e.path("seq").asLong(-1);
                if (seq < 0 || !ZALO_ID.matcher(uid).matches() || text.isBlank()) {
                    continue; // tin hỏng: bỏ qua, không đoán
                }
                Instant at = instant(e, "at");
                out.add(new Inbound(seq, uid, text.length() > 500 ? text.substring(0, 500) : text, at == null ? Instant.now() : at,
                        text(e, "name")));
            }
            out.sort(java.util.Comparator.comparingLong(Inbound::seq));
            inboundFailing = false;
            return Pull.of(out);
        } catch (Exception e) {
            if (!inboundFailing) {
                inboundFailing = true;
                log.warn("Không đọc được tin riêng từ cầu nối: {}", e.getClass().getSimpleName());
            }
            return Pull.failed();
        }
    }

    @Override
    public SentHistory sentHistory(List<SentWindow> windows) {
        if (windows == null || windows.isEmpty() || windows.size() > 50) {
            return SentHistory.failed("BAD_INPUT");
        }
        try {
            var list = new ArrayList<java.util.Map<String, Object>>();
            for (SentWindow w : windows) {
                list.add(java.util.Map.of("id", Long.toString(w.id()), "from", w.from().toEpochMilli(), "to", w.to().toEpochMilli()));
            }
            JsonNode n = call("POST", "/messages/sent-history", JSON.writeValueAsString(java.util.Map.of("windows", list)), 120);
            if (!n.path("ok").asBoolean(false)) {
                return SentHistory.failed(safeCode(text(n, "code")) == null ? "FAILED" : safeCode(text(n, "code")));
            }
            java.util.Set<Long> asked = new java.util.HashSet<>();
            windows.forEach(w -> asked.add(w.id()));
            java.util.Set<Long> found = new java.util.HashSet<>();
            java.util.Set<Long> covered = new java.util.HashSet<>();
            for (JsonNode w : n.path("windows")) {
                String id = w.path("id").asString("");
                if (id.matches("[0-9]{1,18}") && asked.contains(Long.parseLong(id))) {
                    if (w.path("found").asBoolean(false)) {
                        found.add(Long.parseLong(id));
                    }
                    if (w.path("covered").asBoolean(false)) {
                        covered.add(Long.parseLong(id));
                    }
                }
            }
            return new SentHistory(true, null, n.path("complete").asBoolean(false), found, covered);
        } catch (Unreachable e) {
            return SentHistory.failed("BRIDGE_DOWN");
        } catch (Exception e) {
            log.warn("Không đối chiếu được tin đã gửi qua cầu nối: {}", e.getClass().getSimpleName());
            return SentHistory.failed("BRIDGE_ERROR");
        }
    }

    @Override
    public FriendCheck friendsAmong(List<String> uids) {
        if (uids == null || uids.isEmpty() || uids.size() > 500 || !uids.stream().allMatch(u -> u != null && ZALO_ID.matcher(u).matches())) {
            return FriendCheck.failed("BAD_INPUT");
        }
        try {
            JsonNode n = call("POST", "/friends/check", JSON.writeValueAsString(java.util.Map.of("uids", uids)), 60);
            if (!n.path("ok").asBoolean(false)) {
                return FriendCheck.failed(safeCode(text(n, "code")) == null ? "FAILED" : safeCode(text(n, "code")));
            }
            java.util.Set<String> asked = new java.util.HashSet<>(uids);
            List<String> out = new ArrayList<>();
            for (JsonNode f : n.path("friends")) {
                String uid = f.asString("");
                if (asked.contains(uid)) { // chỉ nhận lại đúng những mã đã hỏi, bỏ mọi mã khác
                    out.add(uid);
                }
            }
            java.util.Map<String, String> names = new java.util.HashMap<>();
            for (String uid : out) {
                String name = text(n.path("names"), uid);
                if (name != null) {
                    names.put(uid, name);
                }
            }
            return FriendCheck.of(out, names);
        } catch (Unreachable e) {
            return FriendCheck.failed("BRIDGE_DOWN");
        } catch (Exception e) {
            log.warn("Không đối chiếu được bạn bè qua cầu nối: {}", e.getClass().getSimpleName());
            return FriendCheck.failed("BRIDGE_ERROR");
        }
    }

    @Override
    public FriendRequestState friendRequestState(String uid) {
        return friendRequestObservation(uid).state();
    }

    private static final java.util.Set<String> FRIEND_READ_CODES = java.util.Set.of(
            "BAD_INPUT", "NO_INVITE", "NOT_ACTIVE", "WINDOW", "LIMIT", "GAP", "BUSY", "BAD_RESPONSE",
            "TIMEOUT", "SESSION", "RESTRICTED", "UNKNOWN");

    @Override
    public FriendRequestObservation friendRequestObservation(String uid) {
        return friendRequestObservation(uid, false);
    }

    @Override
    public FriendRequestObservation friendRequestObservation(String uid, boolean verifyDirection) {
        if (uid == null || !ZALO_ID.matcher(uid).matches()) {
            return friendReadFailed("BAD_INPUT");
        }
        try {
            String route = "/friend-requests/status?uid=" + uid + (verifyDirection ? "&verifyDirection=true" : "");
            JsonNode n = call("GET", route, null, 10);
            JsonNode ok = n.path("ok");
            JsonNode state = n.path("state");
            if (ok.isBoolean() && ok.asBoolean() && state.isString()) {
                return switch (state.asString()) {
                    case "FRIENDS" -> new FriendRequestObservation(FriendRequestState.FRIENDS, null);
                    case "OUTGOING" -> new FriendRequestObservation(FriendRequestState.OUTGOING, null);
                    case "INCOMING" -> new FriendRequestObservation(FriendRequestState.INCOMING, null);
                    case "PENDING" -> new FriendRequestObservation(FriendRequestState.PENDING, null);
                    case "OUTGOING_VERIFIED" -> new FriendRequestObservation(FriendRequestState.OUTGOING_VERIFIED, null);
                    case "NONE" -> new FriendRequestObservation(FriendRequestState.NONE, null);
                    default -> friendReadFailed("BAD_RESPONSE");
                };
            }
            String code = n.path("code").asText("");
            return friendReadFailed(ok.isBoolean() && !ok.asBoolean()
                    && (FRIEND_READ_CODES.contains(code) || code.matches("Z[0-9]{1,5}")) ? code : "BAD_RESPONSE");
        } catch (Unreachable e) {
            String reason = e.getCause() == null ? null : e.getCause().getMessage();
            if ("ACCOUNT_MISMATCH".equals(reason) || "ACCOUNT_UNVERIFIED".equals(reason)) {
                return friendReadFailed(reason);
            }
            return friendReadFailed("BRIDGE_DOWN");
        } catch (TimedOut e) {
            return friendReadFailed("TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return friendReadFailed("INTERRUPTED");
        } catch (IOException | RuntimeException e) {
            log.debug("Không đọc được trạng thái lời mời qua cầu nối: {}", e.getClass().getSimpleName());
            return friendReadFailed("HTTP 404".equals(e.getMessage()) ? "UNSUPPORTED" : "BAD_RESPONSE");
        }
    }

    private static FriendRequestObservation friendReadFailed(String code) {
        return new FriendRequestObservation(FriendRequestState.UNAVAILABLE, code);
    }

    @Override
    public AddResult addToGroup(String uid, String zaloGroupId) {
        return addMember(uid, zaloGroupId, null);
    }

    @Override
    public AddResult addSharedGroupMember(SharedGroupTarget target) {
        return addMember(target.uid(), target.bridgeGroupId(), target.accountTag());
    }

    private AddResult addMember(String uid, String zaloGroupId, String requiredTag) {
        if (uid == null || zaloGroupId == null || !ZALO_ID.matcher(uid).matches() || !ZALO_ID.matcher(zaloGroupId).matches()) {
            return AddResult.of(Outcome.PERSON_ERROR, "BAD_ID");
        }
        try {
            String body = JSON.writeValueAsString(java.util.Map.of("uid", uid));
            JsonNode n = call("POST", "/groups/" + zaloGroupId + "/members", body, 45, () -> true, requiredTag);
            Outcome outcome;
            try {
                outcome = Outcome.valueOf(n.path("outcome").asString(""));
            } catch (IllegalArgumentException e) {
                return AddResult.of(Outcome.SYSTEM_ERROR, "BAD_REPLY");
            }
            if (outcome == Outcome.UNREACHABLE) {
                return AddResult.of(Outcome.SYSTEM_ERROR, "BAD_REPLY"); // chỉ chính Adh quyết "không nối được", cầu nối không được nói vậy
            }
            return AddResult.of(outcome, safeCode(text(n, "code")));
        } catch (Unreachable e) {
            return AddResult.of(Outcome.UNREACHABLE, "BRIDGE_DOWN");
        } catch (TimedOut e) {
            // Không biết đã thêm hay chưa: coi là lỗi hệ thống để dừng, người kiểm tra nhóm bằng mắt.
            return AddResult.of(Outcome.SYSTEM_ERROR, "TIMEOUT");
        } catch (Exception e) {
            log.warn("Lỗi khi thêm người vào nhóm qua cầu nối: {}", e.getClass().getSimpleName());
            return AddResult.of(Outcome.SYSTEM_ERROR, "BRIDGE_ERROR");
        }
    }

    // ---------- ZaloMessenger: việc thứ tư (D18), gửi MỘT tin cho MỘT người ----------

    /** Mã không gửi được vì chính cầu nối từ chối TRƯỚC khi chạm Zalo (xem bridge.mjs): chắc chắn chưa có tin nào đi. */
    private static final java.util.Set<String> NOT_SENT_CODES = java.util.Set.of("BUSY", "NOT_CONNECTED", "NOT_ACTIVE", "WINDOW",
            "MSG_LIMIT", "FRIEND_LIMIT", "LOGIN_REQUIRED", "BAD_INPUT", "BAD_PHONE", "BAD_ID", "NOT_REPLYABLE",
            "HUMAN_REPLIED", "HUMAN_CHECK_FAILED", "NO_INVITE", "NO_PREVIOUS", "CUSTOMER_REPLIED", "FRIEND_REQUESTED", "NOT_REQUESTED", ZaloMessageService.FRIEND_LIST_FULL);

    @Override
    public Sent sendByPhone(Kind kind, String phoneDigits, String text) {
        if (kind.followup() || kind == Kind.ASK_FRIEND) {
            return Sent.of(Result.PERSON_ERROR, "BAD_INPUT", true); // tin nhắc và tin nhờ kết bạn lại chỉ theo mã Zalo của người đã nhận Tin 1
        }
        if (phoneDigits == null || !phoneDigits.matches("\\d{8,15}")) {
            return Sent.of(Result.PERSON_ERROR, "BAD_PHONE", true);
        }
        return message(java.util.Map.of("kind", kind.name(), "phone", phoneDigits, "text", String.valueOf(text)));
    }

    @Override
    public Sent sendByUid(Kind kind, String uid, String text) {
        if (uid == null || !ZALO_ID.matcher(uid).matches()) {
            return Sent.of(Result.PERSON_ERROR, "BAD_ID", true);
        }
        return message(java.util.Map.of("kind", kind.name(), "uid", uid, "text", String.valueOf(text)));
    }

    @Override
    public Sent sendReply(String uid, String text, java.util.function.BooleanSupplier stillEligible, boolean skipIfHumanSpoke) {
        if (uid == null || !ZALO_ID.matcher(uid).matches()) {
            return Sent.of(Result.PERSON_ERROR, "BAD_ID", true);
        }
        var body = new java.util.LinkedHashMap<String, Object>(java.util.Map.of("kind", Kind.REPLY.name(), "uid", uid, "text", String.valueOf(text)));
        if (skipIfHumanSpoke) {
            body.put("skipIfHumanSpoke", true);
        }
        return message("/messages", body, stillEligible);
    }

    /** Lời mời kết bạn: chỉ theo mã Zalo của người đã nhận Tin 1 (cầu nối kiểm lại), câu tối đa 150 ký tự. */
    @Override
    public Sent sendFriendRequest(String uid, String text) {
        if (uid == null || !ZALO_ID.matcher(uid).matches()) {
            return Sent.of(Result.PERSON_ERROR, "BAD_ID", true);
        }
        if (text == null || text.isBlank() || text.strip().length() > 150) {
            return Sent.of(Result.PERSON_ERROR, "BAD_INPUT", true);
        }
        return message("/friend-requests", java.util.Map.of("uid", uid, "text", text.strip()));
    }

    /** Thu hồi lời mời kết bạn đã gửi (25/11/2026): chỉ theo mã Zalo, cầu nối kiểm lại là lời mời do chính nó đã gửi. */
    @Override
    public Sent undoFriendRequest(String uid) {
        if (uid == null || !ZALO_ID.matcher(uid).matches()) {
            return Sent.of(Result.PERSON_ERROR, "BAD_ID", true);
        }
        return message("/friend-requests/undo", java.util.Map.of("uid", uid));
    }

    /** Nhận lời mời kết bạn của khách (25/11/2026): chỉ theo mã Zalo, cầu nối kiểm lại là người đã nhận Tin 1 và vừa tự gửi lời mời tới. */
    @Override
    public Sent acceptFriendRequest(String uid) {
        if (uid == null || !ZALO_ID.matcher(uid).matches()) {
            return Sent.of(Result.PERSON_ERROR, "BAD_ID", true);
        }
        return message("/friend-requests/accept", java.util.Map.of("uid", uid));
    }

    @Override
    public List<String> incomingRequests() {
        try {
            JsonNode n = call("GET", "/friend-requests/incoming", null, 10);
            List<String> out = new ArrayList<>();
            for (JsonNode e : n.path("uids")) {
                String uid = e.asString("");
                if (ZALO_ID.matcher(uid).matches()) {
                    out.add(uid);
                }
            }
            return out;
        } catch (Exception e) {
            log.warn("Không đọc được lời mời kết bạn đến từ cầu nối: {}", e.getClass().getSimpleName());
            return List.of();
        }
    }

    private Sent message(java.util.Map<String, String> body) {
        return message("/messages", body);
    }

    private Sent message(String path, java.util.Map<String, ?> body) {
        return message(path, body, () -> true);
    }

    private Sent message(String path, java.util.Map<String, ?> body, java.util.function.BooleanSupplier stillEligible) {
        try {
            JsonNode n = call("POST", path, JSON.writeValueAsString(body), 90, stillEligible);
            Result result;
            try {
                result = Result.valueOf(n.path("outcome").asString(""));
            } catch (IllegalArgumentException e) {
                return Sent.of(Result.SYSTEM_ERROR, "BAD_REPLY", false);
            }
            if (result == Result.UNREACHABLE) {
                return Sent.of(Result.SYSTEM_ERROR, "BAD_REPLY", false); // chỉ chính Adh quyết "không nối được"
            }
            String code = safeCode(text(n, "code"));
            String uid = text(n, "uid");
            if (uid != null && !ZALO_ID.matcher(uid).matches()) {
                uid = null;
            }
            boolean notSent = result == Result.RATE_LIMITED
                    || ((result == Result.RESTRICTED || result == Result.SESSION_LOST || result == Result.SYSTEM_ERROR
                    || result == Result.PERSON_ERROR) && code != null && NOT_SENT_CODES.contains(code));
            int retry = Math.max(0, Math.min(3600, n.path("retryAfterSec").asInt(0)));
            return new Sent(result, code, uid, retry, notSent, text(n, "name"));
        } catch (ReplyNoLongerEligible e) {
            return ZaloMessenger.replyNoLongerEligible();
        } catch (Unreachable e) {
            String reason = e.getCause() == null ? null : e.getCause().getMessage();
            return Sent.of(Result.UNREACHABLE, "HALTED".equals(reason) || "ACCOUNT_UNVERIFIED".equals(reason)
                    || "ACCOUNT_MISMATCH".equals(reason) ? reason : "BRIDGE_DOWN", true);
        } catch (TimedOut e) {
            return Sent.of(Result.SYSTEM_ERROR, "TIMEOUT", false); // không biết đã gửi hay chưa
        } catch (Exception e) {
            log.warn("Lỗi khi gửi tin qua cầu nối: {}", e.getClass().getSimpleName());
            return Sent.of(Result.SYSTEM_ERROR, "BRIDGE_ERROR", false);
        }
    }

    /** Thả tim vào một tin đến (cầu nối kiểm lại: bật đọc tin riêng, tin trong 24 giờ, một lần mỗi tin, khung giờ, khoảng nghỉ, cầu dao). */
    @Override
    public Reacted heart(long seq, String uid) {
        if (seq <= 0 || uid == null || !ZALO_ID.matcher(uid).matches()) {
            return Reacted.failed("BAD_INPUT", true);
        }
        try {
            JsonNode n = call("POST", "/reactions", JSON.writeValueAsString(java.util.Map.of("seq", seq)), 30);
            String outcome = n.path("outcome").asString("");
            if ("OK".equals(outcome)) {
                return Reacted.done();
            }
            String code = safeCode(text(n, "code"));
            boolean notSent = "RATE_LIMITED".equals(outcome) || (code != null && NOT_SENT_CODES.contains(code))
                    || "NOT_REACTABLE".equals(code) || "REACT_LIMIT".equals(code) || "WINDOW".equals(code);
            String tripReason = switch (outcome) {
                case "RESTRICTED", "SYSTEM_ERROR" -> code == null ? outcome : outcome + ":" + code;
                case "RATE_LIMITED", "PERSON_ERROR", "SESSION_LOST" -> null;
                default -> "TIN_INTERRUPTED";
            };
            return new Reacted(false, code == null ? (outcome.isBlank() ? "BAD_REPLY" : outcome) : code, notSent, tripReason);
        } catch (Unreachable e) {
            return Reacted.failed("BRIDGE_DOWN", true);
        } catch (TimedOut e) {
            return new Reacted(false, "TIMEOUT", false, "TIN_INTERRUPTED");
        } catch (Exception e) {
            log.warn("Lỗi khi thả tim qua cầu nối: {}", e.getClass().getSimpleName());
            return new Reacted(false, "BRIDGE_ERROR", false, "TIN_INTERRUPTED");
        }
    }

    // ---------- ZaloGroupMaker: việc thứ năm (D19), tạo MỘT nhóm ----------

    /** Mã cầu nối từ chối TRƯỚC khi chạm Zalo (xem bridge.mjs createGroup): chắc chắn chưa tạo nhóm nào. */
    private static final java.util.Set<String> NOT_CREATED_CODES = java.util.Set.of("BAD_NAME", "BAD_MEMBERS", "BAD_DEPUTY", "BAD_WELCOME", "LOGIN_REQUIRED",
            "NOT_ACTIVE", "NOT_CONNECTED", "BUSY", "WINDOW", "GROUP_LIMIT");

    @Override
    public Created createGroup(String name, List<String> memberUids, String deputyUid, String welcome) {
        if (name == null || name.isBlank() || name.length() > 100) {
            return Created.of(ZaloGroupMaker.GroupOutcome.PERSON_ERROR, "BAD_NAME", true);
        }
        if (memberUids == null || memberUids.isEmpty() || memberUids.size() > 5
                || memberUids.stream().anyMatch(u -> u == null || !ZALO_ID.matcher(u).matches())) {
            return Created.of(ZaloGroupMaker.GroupOutcome.PERSON_ERROR, "BAD_MEMBERS", true);
        }
        if (deputyUid != null && !ZALO_ID.matcher(deputyUid).matches()) {
            return Created.of(ZaloGroupMaker.GroupOutcome.PERSON_ERROR, "BAD_DEPUTY", true);
        }
        if (welcome != null && (welcome.isBlank() || welcome.length() > 1500)) {
            return Created.of(ZaloGroupMaker.GroupOutcome.PERSON_ERROR, "BAD_WELCOME", true);
        }
        try {
            java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
            body.put("name", name);
            body.put("members", memberUids);
            if (deputyUid != null) {
                body.put("deputy", deputyUid);
            }
            if (welcome != null) {
                body.put("welcome", welcome);
            }
            JsonNode n = call("POST", "/groups", JSON.writeValueAsString(body), 120);
            ZaloGroupMaker.GroupOutcome outcome;
            try {
                outcome = ZaloGroupMaker.GroupOutcome.valueOf(n.path("outcome").asString(""));
            } catch (IllegalArgumentException e) {
                return Created.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BAD_REPLY", false);
            }
            if (outcome == ZaloGroupMaker.GroupOutcome.UNREACHABLE) {
                return Created.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BAD_REPLY", false); // chỉ chính Adh quyết "không nối được"
            }
            String code = safeCode(text(n, "code"));
            if (outcome != ZaloGroupMaker.GroupOutcome.OK) {
                int retry = Math.max(0, Math.min(86400, n.path("retryAfterSec").asInt(0)));
                boolean notCreated = outcome == ZaloGroupMaker.GroupOutcome.RATE_LIMITED || (code != null && NOT_CREATED_CODES.contains(code));
                return new Created(outcome, code, null, null, List.of(), List.of(), "NONE", retry, notCreated);
            }
            String groupId = text(n, "groupId");
            if (groupId == null || !ZALO_ID.matcher(groupId).matches()) {
                return Created.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BAD_REPLY", false); // nhóm có thể đã tạo nhưng không có mã: dừng
            }
            String link = text(n, "link");
            if (link != null && !link.startsWith("https://")) {
                link = null;
            }
            String deputy = text(n, "deputy");
            if (!"OK".equals(deputy) && !"FAILED".equals(deputy)) {
                deputy = "NONE";
            }
            String welcomeState = text(n, "welcome");
            if (welcome == null) {
                welcomeState = "NONE";
            } else if (!"OK".equals(welcomeState) && !"SKIPPED".equals(welcomeState)) {
                welcomeState = "FAILED"; // không rõ kết quả cũng coi là lỗi: không bao giờ gửi lại
            }
            return new Created(outcome, null, groupId, link, uidList(n.path("added"), memberUids), uidList(n.path("failed"), memberUids),
                    deputy, "FAILED".equals(deputy) ? safeCode(text(n, "deputyCode")) : null, 0, false, welcomeState);
        } catch (Unreachable e) {
            return Created.of(ZaloGroupMaker.GroupOutcome.UNREACHABLE, "BRIDGE_DOWN", true);
        } catch (TimedOut e) {
            return Created.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "TIMEOUT", false); // không biết đã tạo hay chưa
        } catch (Exception e) {
            log.warn("Lỗi khi tạo nhóm qua cầu nối: {}", e.getClass().getSimpleName());
            return Created.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BRIDGE_ERROR", false);
        }
    }

    @Override
    public DeputyResult setDeputy(String groupId, String deputyUid) {
        return dispatchDeputy(groupId, deputyUid, null, null, () -> true, false);
    }

    @Override
    public DeputyResult reconcileDeputyUnknownRole(String groupId, String deputyUid, String accountTag,
                                                    java.util.function.BooleanSupplier stillEligible) {
        if (accountTag == null || !accountTag.matches("[0-9a-f]{12}")) {
            return DeputyResult.of(GroupOutcome.UNREACHABLE, "ACCOUNT_UNVERIFIED");
        }
        return dispatchDeputy(groupId, deputyUid, false, accountTag, stillEligible, true);
    }

    @Override
    public DeputyResult reconcileDeputy(String groupId, String deputyUid, boolean alreadyMember, String accountTag,
                                         java.util.function.BooleanSupplier stillEligible) {
        if (accountTag == null || !accountTag.matches("[0-9a-f]{12}")) {
            return DeputyResult.of(GroupOutcome.UNREACHABLE, "ACCOUNT_UNVERIFIED");
        }
        return dispatchDeputy(groupId, deputyUid, alreadyMember, accountTag, stillEligible, false);
    }

    private DeputyResult dispatchDeputy(String groupId, String deputyUid, Boolean alreadyMember, String accountTag,
                                        java.util.function.BooleanSupplier stillEligible, boolean allowUnknownRole) {
        if (groupId == null || !ZALO_ID.matcher(groupId).matches() || deputyUid == null || !ZALO_ID.matcher(deputyUid).matches()) {
            return DeputyResult.of(ZaloGroupMaker.GroupOutcome.PERSON_ERROR, "BAD_ID");
        }
        try {
            var body = alreadyMember == null ? java.util.Map.<String, Object>of("uid", deputyUid)
                    : allowUnknownRole ? java.util.Map.<String, Object>of("uid", deputyUid, "alreadyMember", alreadyMember, "allowUnknownRole", true)
                    : java.util.Map.<String, Object>of("uid", deputyUid, "alreadyMember", alreadyMember);
            JsonNode n = call("POST", "/groups/" + groupId + "/deputy", JSON.writeValueAsString(body),
                    alreadyMember == null ? 60 : 75, stillEligible, accountTag);
            ZaloGroupMaker.GroupOutcome outcome;
            try {
                outcome = ZaloGroupMaker.GroupOutcome.valueOf(n.path("outcome").asString(""));
            } catch (IllegalArgumentException e) {
                return DeputyResult.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BAD_REPLY");
            }
            if (outcome == ZaloGroupMaker.GroupOutcome.UNREACHABLE) {
                return DeputyResult.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BAD_REPLY");
            }
            String code = safeCode(text(n, "code"));
            if (outcome != ZaloGroupMaker.GroupOutcome.OK) {
                return DeputyResult.of(outcome, code);
            }
            return new DeputyResult(outcome, code, "OK".equals(text(n, "deputy")) ? "OK" : "FAILED");
        } catch (ReplyNoLongerEligible e) {
            return DeputyResult.of(GroupOutcome.UNREACHABLE, "STALE_TARGET");
        } catch (Unreachable e) {
            return DeputyResult.of(ZaloGroupMaker.GroupOutcome.UNREACHABLE, "BRIDGE_DOWN");
        } catch (TimedOut e) {
            return DeputyResult.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "TIMEOUT");
        } catch (Exception e) {
            log.warn("Lỗi khi đặt phó nhóm qua cầu nối: {}", e.getClass().getSimpleName());
            return DeputyResult.of(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR, "BRIDGE_ERROR");
        }
    }

    /** Chỉ nhận những mã nằm trong danh sách đã gửi đi: cầu nối không thể "thêm" người lạ vào kết quả. */
    private static List<String> uidList(JsonNode arr, List<String> allowed) {
        List<String> out = new ArrayList<>();
        for (JsonNode e : arr) {
            String v = e.asString("");
            if (allowed.contains(v) && !out.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }

    // ---------- ZaloPersonFinder: việc thứ sáu (D19), tra MỘT số để xác nhận mẹ ----------

    private static final java.util.regex.Pattern AVATAR = java.util.regex.Pattern.compile("^data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]{1,150000}$");

    @Override
    public Found findByPhone(String phoneDigits) {
        if (phoneDigits == null || !phoneDigits.matches("\\d{8,15}")) {
            return Found.of(FindResult.PERSON_ERROR, "BAD_PHONE");
        }
        try {
            JsonNode n = call("POST", "/people/lookup", JSON.writeValueAsString(java.util.Map.of("phone", phoneDigits)), 40);
            FindResult result;
            try {
                result = FindResult.valueOf(n.path("outcome").asString(""));
            } catch (IllegalArgumentException e) {
                return Found.of(FindResult.SYSTEM_ERROR, "BAD_REPLY");
            }
            if (result == FindResult.UNREACHABLE) {
                return Found.of(FindResult.SYSTEM_ERROR, "BAD_REPLY"); // chỉ chính Adh quyết "không nối được"
            }
            String code = safeCode(text(n, "code"));
            if (result != FindResult.OK) {
                int retry = Math.max(0, Math.min(3600, n.path("retryAfterSec").asInt(0)));
                return new Found(result, code, null, null, null, retry);
            }
            String uid = text(n, "uid");
            if (uid == null || !ZALO_ID.matcher(uid).matches()) {
                return Found.of(FindResult.SYSTEM_ERROR, "BAD_REPLY");
            }
            String name = text(n, "name");
            name = name == null ? "" : name.replaceAll("\\p{Cntrl}", " ").strip();
            if (name.length() > 120) {
                name = name.substring(0, 120);
            }
            String avatar = text(n, "avatar");
            if (avatar != null && !AVATAR.matcher(avatar).matches()) {
                avatar = null; // chỉ nhận ảnh nhỏ đúng dạng, không nhận đường dẫn ngoài
            }
            return new Found(FindResult.OK, null, uid, name, avatar, 0);
        } catch (Unreachable e) {
            return Found.of(FindResult.UNREACHABLE, "BRIDGE_DOWN");
        } catch (TimedOut e) {
            return Found.of(FindResult.SYSTEM_ERROR, "TIMEOUT");
        } catch (Exception e) {
            log.warn("Lỗi khi tra người qua cầu nối: {}", e.getClass().getSimpleName());
            return Found.of(FindResult.SYSTEM_ERROR, "BRIDGE_ERROR");
        }
    }

    // ---------- ZaloSession: phiên đăng nhập ----------

    @Override
    public GroupList listGroups() {
        try {
            JsonNode n = call("GET", "/groups", null, 60);
            if (!n.path("ok").asBoolean(false)) {
                String code = safeCode(text(n, "code"));
                return GroupList.failed(code == null ? "LIST_FAILED" : code);
            }
            List<ZaloGroup> out = new ArrayList<>();
            for (JsonNode g : n.path("groups")) {
                String id = g.path("id").asString("");
                if (!ZALO_ID.matcher(id).matches()) {
                    continue; // dòng hỏng: bỏ qua, không đoán
                }
                String name = g.path("name").asString("").strip();
                out.add(new ZaloGroup(id, name.isEmpty() ? "(không tên)" : name.substring(0, Math.min(120, name.length())),
                        g.path("members").asInt(0), g.path("adminOnlyAdd").asBoolean(false), g.path("isAdmin").asBoolean(false)));
            }
            out.sort(java.util.Comparator.comparing(ZaloGroup::name, String.CASE_INSENSITIVE_ORDER));
            return new GroupList(true, null, out);
        } catch (Unreachable e) {
            return GroupList.failed("BRIDGE_DOWN");
        } catch (Exception e) {
            log.warn("Không đọc được danh sách nhóm từ cầu nối: {}", e.getClass().getSimpleName());
            return GroupList.failed("LIST_FAILED");
        }
    }

    @Override
    public GroupInspection inspectGroup(String bridgeGroupId) {
        if (bridgeGroupId == null || !ZALO_ID.matcher(bridgeGroupId).matches()) {
            return GroupInspection.failed("BAD_ID");
        }
        try {
            JsonNode n = call("GET", "/groups/" + bridgeGroupId + "/inspect", null, 12);
            if (!n.path("ok").asBoolean(false)) {
                String code = safeCode(text(n, "code"));
                return GroupInspection.failed(code == null ? "INSPECT_FAILED" : code);
            }
            String tag = text(n, "accountTag");
            if (tag == null || !tag.matches("[0-9a-f]{12}") || !n.path("present").isBoolean()) {
                return GroupInspection.failed("BAD_RESPONSE");
            }
            boolean present = n.path("present").asBoolean();
            if (present && (!n.path("adminOnlyAdd").isBoolean() || !n.path("admin").isBoolean())) {
                return GroupInspection.failed("BAD_RESPONSE");
            }
            return new GroupInspection(true, present, n.path("adminOnlyAdd").asBoolean(false),
                    n.path("admin").asBoolean(false), text(n, "inviteLink"), tag, null);
        } catch (Unreachable e) {
            return GroupInspection.failed("BRIDGE_DOWN");
        } catch (Exception e) {
            log.warn("Không kiểm tra được nhóm từ cầu nối: {}", e.getClass().getSimpleName());
            return GroupInspection.failed("INSPECT_FAILED");
        }
    }

    @Override
    public DeputyInspection inspectDeputy(String groupId, String deputyUid, String accountTag) {
        if (groupId == null || !ZALO_ID.matcher(groupId).matches() || deputyUid == null || !ZALO_ID.matcher(deputyUid).matches()
                || accountTag == null || !accountTag.matches("[0-9a-f]{12}")) {
            return DeputyInspection.failed("BAD_INPUT");
        }
        try {
            JsonNode n = call("GET", "/groups/" + groupId + "/inspect?deputyUid=" + deputyUid,
                    null, 12, () -> true, accountTag);
            if (!n.path("ok").asBoolean(false)) {
                return DeputyInspection.failed(safeCode(text(n, "code")));
            }
            if (accountTag.equals(text(n, "accountTag")) && n.path("present").isBoolean()
                    && !n.path("present").asBoolean()) {
                return DeputyInspection.failed("NOT_IN_GROUP");
            }
            String role = text(n, "deputyRole");
            if (!accountTag.equals(text(n, "accountTag")) || !groupId.equals(text(n, "groupId"))
                    || !n.path("present").asBoolean(false) || !n.path("owner").isBoolean()
                    || role == null || !java.util.Set.of("ADMIN", "MEMBER", "ABSENT", "UNKNOWN").contains(role)) {
                return DeputyInspection.failed("BAD_RESPONSE");
            }
            return new DeputyInspection("OK", null, groupId, n.path("owner").asBoolean(), role, diag(n.path("deputyDiag")));
        } catch (Unreachable e) {
            return DeputyInspection.failed("BRIDGE_DOWN");
        } catch (Exception e) {
            return DeputyInspection.failed("INSPECT_FAILED");
        }
    }

    /** Chỉ nhận các con số đếm đã biết khóa (tối đa vài ký tự mỗi số); bỏ mọi thứ khác để không đưa chữ lạ vào nhật ký. */
    private static String diag(JsonNode d) {
        if (d == null || !d.isObject()) return null;
        StringBuilder out = new StringBuilder();
        for (String key : new String[]{"hasMore", "total", "memberIds", "currentMems", "pending"}) {
            JsonNode v = d.path(key);
            if (v.isInt() && v.asInt() >= 0 && v.asInt() <= 100000) {
                out.append(out.length() == 0 ? "" : " ").append(key).append('=').append(v.asInt());
            }
        }
        if (d.path("pendingTarget").isBoolean()) {
            out.append(out.length() == 0 ? "" : " ").append("pendingTarget=").append(d.path("pendingTarget").asBoolean());
        }
        return out.length() == 0 ? null : out.toString();
    }

    @Override
    public String resolveGroupInviteLink(String inviteLink, String accountTag) {
        if (inviteLink == null || !inviteLink.matches("https://zalo\\.me/g/[a-zA-Z0-9_-]{1,100}")
                || accountTag == null || !accountTag.matches("[0-9a-f]{12}")) {
            return null;
        }
        try {
            String encoded = java.net.URLEncoder.encode(inviteLink, java.nio.charset.StandardCharsets.UTF_8);
            JsonNode result = call("GET", "/groups/join-target?inviteLink=" + encoded, null, 12, () -> true, accountTag);
            String code = text(result, "groupId");
            return result.path("ok").asBoolean(false) && code != null && ZALO_ID.matcher(code).matches() ? code : null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public JoinGroupResult joinGroupViaLink(String expectedGroupId, String inviteLink, String accountTag) {
        if (expectedGroupId == null || !ZALO_ID.matcher(expectedGroupId).matches()
                || inviteLink == null || !inviteLink.matches("https://zalo\\.me/g/[a-zA-Z0-9_-]{1,100}")
                || accountTag == null || !accountTag.matches("[0-9a-f]{12}")) {
            return JoinGroupResult.of(JoinGroupOutcome.NOT_DISPATCHED, "BAD_INPUT");
        }
        try {
            String body = JSON.writeValueAsString(java.util.Map.of("inviteLink", inviteLink, "ownerVerified", true));
            JsonNode result = call("POST", "/groups/" + expectedGroupId + "/join", body, 36, () -> true, accountTag);
            JoinGroupOutcome outcome = JoinGroupOutcome.valueOf(result.path("outcome").asString(""));
            String code = safeCode(text(result, "code"));
            String groupId = text(result, "groupId");
            if (outcome == JoinGroupOutcome.JOINED && !expectedGroupId.equals(groupId)) {
                return JoinGroupResult.of(JoinGroupOutcome.UNKNOWN, "TARGET_UNCONFIRMED");
            }
            return new JoinGroupResult(outcome, code, expectedGroupId.equals(groupId) ? groupId : null);
        } catch (Unreachable e) {
            return JoinGroupResult.of(JoinGroupOutcome.NOT_DISPATCHED, "BRIDGE_UNREACHABLE");
        } catch (TimedOut e) {
            return JoinGroupResult.of(JoinGroupOutcome.UNKNOWN, "TIMEOUT");
        } catch (Exception e) {
            // Sai khóa, sai tài khoản hay cầu nối cũ chưa có đường này: cầu nối từ chối TRƯỚC khi gọi Zalo, được phép yêu cầu lại.
            if (e instanceof IOException && e.getMessage() != null && e.getMessage().matches("HTTP (401|404|409)")) {
                return JoinGroupResult.of(JoinGroupOutcome.NOT_DISPATCHED, "BRIDGE_REFUSED");
            }
            log.warn("Lỗi yêu cầu tham gia nhóm qua cầu nối: {}", e.getClass().getSimpleName());
            return JoinGroupResult.of(JoinGroupOutcome.UNKNOWN, "JOIN_RESULT_UNKNOWN");
        }
    }

    @Override
    public Login startLogin() {
        return login("POST");
    }

    @Override
    public Login loginStatus() {
        return login("GET");
    }

    private Login login(String method) {
        try {
            JsonNode n = call(method, "/session/login", method.equals("POST") ? "{}" : null, 20);
            LoginState state;
            try {
                state = LoginState.valueOf(n.path("state").asString(""));
            } catch (IllegalArgumentException e) {
                state = LoginState.FAILED;
            }
            byte[] png = null;
            String qr = text(n, "qr");
            if (qr != null && !qr.isBlank()) {
                png = Base64.getDecoder().decode(qr);
            }
            String scanned = text(n, "scannedId");
            if (state != LoginState.ACCOUNT_MISMATCH || scanned == null || !ZALO_ID.matcher(scanned).matches()) {
                scanned = null; // chỉ nhận mã chữ số, và chỉ khi sai tài khoản
            }
            return new Login(state, png, scanned);
        } catch (Exception e) {
            return Login.of(LoginState.FAILED);
        }
    }

    @Override
    public boolean logout() {
        return post("/session/logout");
    }

    @Override
    public boolean stop() {
        return post("/session/stop");
    }

    @Override
    public boolean resume() {
        return post("/session/resume");
    }

    private boolean post(String path) {
        try {
            return call("POST", path, "{}", 20).path("ok").asBoolean(false);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- HTTP ----------

    private static final class Unreachable extends RuntimeException {
        Unreachable(Throwable cause) {
            super(cause);
        }
    }

    private static final class TimedOut extends RuntimeException {
        TimedOut(Throwable cause) {
            super(cause);
        }
    }

    private JsonNode call(String method, String path, String body, int timeoutSeconds) throws IOException, InterruptedException {
        return call(method, path, body, timeoutSeconds, () -> true);
    }

    private static final class ReplyNoLongerEligible extends RuntimeException {
    }

    private JsonNode call(String method, String path, String body, int timeoutSeconds, java.util.function.BooleanSupplier stillEligible)
            throws IOException, InterruptedException {
        return call(method, path, body, timeoutSeconds, stillEligible, null);
    }

    private JsonNode call(String method, String path, String body, int timeoutSeconds,
                          java.util.function.BooleanSupplier stillEligible, String requiredTag)
            throws IOException, InterruptedException {
        if ("/status".equals(path)) {
            return exchange(method, path, body, timeoutSeconds, null);
        }
        String expected = pinnedTag.get();
        if (requiredTag != null && !requiredTag.equals(expected)) {
            throw new Unreachable(new IOException("ACCOUNT_MISMATCH"));
        }
        if (expected == null && requiresPin) {
            if (!"/session/login".equals(path)) {
                throw new Unreachable(new IOException("ACCOUNT_UNVERIFIED"));
            }
            expected = bootstrapTag();
        } else if (expected != null) {
            checkTag(expected);
        }
        if (!stillEligible.getAsBoolean()) {
            throw new ReplyNoLongerEligible();
        }
        if ("POST".equals(method) && !path.startsWith("/session/")
                && !"/friends/check".equals(path) && !"/people/lookup".equals(path) && writesPaused.getAsBoolean()) {
            throw new Unreachable(new IOException("HALTED"));
        }
        return exchange(method, path, body, timeoutSeconds, expected);
    }

    private String bootstrapTag() throws InterruptedException {
        try {
            String primary = primaryTag.get();
            String actual = text(exchange("GET", "/status", null, 10, null), "accountTag");
            if (primary == null || actual == null || primary.equals(actual)) {
                throw new IOException("ACCOUNT_UNVERIFIED");
            }
            return actual;
        } catch (IOException | TimedOut e) {
            throw new Unreachable(e);
        }
    }

    private void checkTag(String expected) throws InterruptedException {
        try {
            String actual = text(exchange("GET", "/status", null, 10, null), "accountTag");
            if (!expected.equals(actual)) {
                throw new IOException("ACCOUNT_MISMATCH");
            }
        } catch (IOException | TimedOut e) {
            throw new Unreachable(e); // chưa gửi yêu cầu tác động tới cầu nối
        }
    }

    private JsonNode exchange(String method, String path, String body, int timeoutSeconds, String expected)
            throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(timeoutSeconds))
                .header("X-Bridge-Key", key).header("Accept", "application/json");
        if (expected != null) {
            b.header("X-Bridge-Account-Tag", expected);
        }
        if (body != null) {
            b.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        } else {
            b.method(method, HttpRequest.BodyPublishers.noBody());
        }
        try {
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            if (expected != null && r.statusCode() == 409 && "account_mismatch".equals(text(JSON.readTree(r.body()), "error"))) {
                throw new Unreachable(new IOException("ACCOUNT_MISMATCH"));
            }
            if (r.statusCode() != 200) {
                throw new IOException("HTTP " + r.statusCode());
            }
            return JSON.readTree(r.body());
        } catch (HttpConnectTimeoutException | ConnectException e) {
            throw new Unreachable(e);
        } catch (HttpTimeoutException e) {
            throw new TimedOut(e);
        }
        // Mọi lỗi khác (đứt giữa chừng, kênh đóng...) có thể xảy ra SAU khi yêu cầu đã tới cầu nối: không coi là "chưa chạm Zalo".
    }

    private static State state(String raw) {
        try {
            return State.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return State.UNREACHABLE;
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isNull() || v.isMissingNode() ? null : v.asString();
    }

    private static Instant instant(JsonNode n, String field) {
        String s = text(n, field);
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String safeTripReason(String reason) {
        if (reason == null) {
            return null;
        }
        String[] parts = reason.split(":", 2);
        if (!parts[0].matches("[A-Z][A-Z0-9_]{0,39}")) {
            return null;
        }
        return parts.length == 2 && parts[1].matches("[A-Z0-9_-]{1,40}") ? reason : parts[0];
    }

    /** Mã lỗi chỉ gồm chữ, số, gạch: không để chuỗi lạ (có thể chứa dữ liệu khách) lọt vào nhật ký. */
    static String safeCode(String code) {
        if (code == null) {
            return null;
        }
        String c = code.replaceAll("[^A-Za-z0-9_\\-]", "");
        return c.isEmpty() ? null : c.substring(0, Math.min(40, c.length()));
    }
}
