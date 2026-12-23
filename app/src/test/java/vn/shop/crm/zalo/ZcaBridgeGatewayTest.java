package vn.shop.crm.zalo;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Hợp đồng HTTP giữa Adh và dịch vụ cầu nối (docs/ZALO-BRIDGE-API.md), thử với máy chủ giả trong bộ nhớ. */
class ZcaBridgeGatewayTest {

    HttpServer server;
    ZcaBridgeGateway gateway;
    final List<String> requests = new ArrayList<>();
    final List<String> keys = new ArrayList<>();
    final List<String> accountTags = new ArrayList<>();
    final List<String> bodies = new ArrayList<>();
    final AtomicReference<String> reply = new AtomicReference<>("{}");
    volatile int httpStatus = 200;
    volatile int postStatus = 0; // khác 0: mã trả riêng cho yêu cầu POST
    volatile long delayMillis = 0;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            requests.add(ex.getRequestMethod() + " " + ex.getRequestURI());
            keys.add(ex.getRequestHeaders().getFirst("X-Bridge-Key"));
            accountTags.add(ex.getRequestHeaders().getFirst("X-Bridge-Account-Tag"));
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] out = reply.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(postStatus != 0 && "POST".equals(ex.getRequestMethod()) ? postStatus : httpStatus, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        server.start();
        gateway = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void doiChieuBanBeChiNhanLaiDungMaDaHoiVaChiGuiMaDaHoi() {
        reply.set("{\"ok\":true,\"friends\":[\"501\",\"777\"],\"names\":{\"501\":\"Bố Bin\",\"777\":\"Người Lạ\"}}");
        ZaloGateway.FriendCheck r = gateway.friendsAmong(List.of("501", "502"));
        assertThat(r.ok()).isTrue();
        assertThat(r.friends()).containsExactly("501"); // mã 777 không được hỏi thì bỏ
        assertThat(r.names()).containsExactly(java.util.Map.entry("501", "Bố Bin"));
        assertThat(requests).containsExactly("POST /friends/check");
        assertThat(bodies.get(0)).contains("501").contains("502");
        reply.set("{\"ok\":false,\"code\":\"WINDOW\"}");
        assertThat(gateway.friendsAmong(List.of("501"))).isEqualTo(ZaloGateway.FriendCheck.failed("WINDOW"));
        // đầu vào sai thì không gọi cầu nối
        int calls = requests.size();
        assertThat(gateway.friendsAmong(List.of("abc")).code()).isEqualTo("BAD_INPUT");
        assertThat(gateway.friendsAmong(List.of()).code()).isEqualTo("BAD_INPUT");
        assertThat(requests).hasSize(calls);
    }

    @Test
    void cauNoiTuChoiTruocKhiGoiZaloThiYeuCauThamGiaNhomLaChuaPhat() {
        String tag = "000000000002";
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> tag, true, () -> null, () -> false);
        reply.set("{\"accountTag\":\"000000000002\",\"error\":\"account_unverified\"}");
        for (int refused : new int[]{401, 404, 409}) {
            postStatus = refused;
            var r = guarded.joinGroupViaLink("123", "https://zalo.me/g/abc", tag);
            assertThat(r.outcome()).isEqualTo(ZaloSession.JoinGroupOutcome.NOT_DISPATCHED);
            assertThat(r.code()).isEqualTo("BRIDGE_REFUSED");
        }
        postStatus = 500; // có thể đã gọi Zalo: vẫn là chưa rõ
        assertThat(guarded.joinGroupViaLink("123", "https://zalo.me/g/abc", tag).outcome())
                .isEqualTo(ZaloSession.JoinGroupOutcome.UNKNOWN);
    }

    @Test
    void docTrangThaiLoiMoiChiDungGetVaXacMinhTaiKhoan() {
        String tag = "000000000002";
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> tag, true, () -> null, () -> true);
        reply.set("""
                {"state":"OUTGOING","accountTag":"000000000002","ok":true}
                """);

        assertThat(guarded.friendRequestState("501")).isEqualTo(ZaloLink.FriendRequestState.OUTGOING);
        assertThat(requests).containsExactly("GET /status", "GET /friend-requests/status?uid=501");
        assertThat(keys).containsExactly("khoa-chung", "khoa-chung");
        assertThat(accountTags).containsExactly(null, tag);
        assertThat(bodies).containsExactly("", "");

        reply.set("{\"accountTag\":\"000000000099\",\"ok\":true,\"state\":\"NONE\"}");
        assertThat(guarded.friendRequestState("501")).isEqualTo(ZaloLink.FriendRequestState.UNAVAILABLE);
        assertThat(requests).hasSize(3).last().isEqualTo("GET /status");
    }

    @Test
    void chiNhanTrangThaiLoiMoiTuPhanHoiHopLe() {
        for (var state : List.of(ZaloLink.FriendRequestState.FRIENDS, ZaloLink.FriendRequestState.OUTGOING,
                ZaloLink.FriendRequestState.INCOMING, ZaloLink.FriendRequestState.NONE,
                ZaloLink.FriendRequestState.PENDING, ZaloLink.FriendRequestState.OUTGOING_VERIFIED)) {
            reply.set("{\"ok\":true,\"state\":\"" + state.name() + "\"}");
            assertThat(gateway.friendRequestState("501")).isEqualTo(state);
        }
        for (String invalid : List.of("{}", "{\"ok\":false,\"code\":\"TIMEOUT\",\"state\":\"NONE\"}",
                "{\"ok\":\"true\",\"state\":\"NONE\"}", "{\"ok\":1,\"state\":\"NONE\"}",
                "{\"ok\":true,\"state\":\"OTHER\"}", "{\"ok\":true,\"state\":null}", "{\"ok\":true}")) {
            reply.set(invalid);
            assertThat(gateway.friendRequestState("501")).as(invalid).isEqualTo(ZaloLink.FriendRequestState.UNAVAILABLE);
        }
        httpStatus = 404; // bridge phiên bản cũ
        assertThat(gateway.friendRequestState("501")).isEqualTo(ZaloLink.FriendRequestState.UNAVAILABLE);
        int calls = requests.size();
        assertThat(gateway.friendRequestState("501&uid=502")).isEqualTo(ZaloLink.FriendRequestState.UNAVAILABLE);
        assertThat(gateway.friendRequestState(null)).isEqualTo(ZaloLink.FriendRequestState.UNAVAILABLE);
        assertThat(requests).hasSize(calls);
    }

    @Test
    void xacMinhChieuChiBatKhiDuocYeuCauVaDongGhimTaiKhoan() {
        String tag = "000000000002";
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> tag, true, () -> null, () -> true);
        reply.set("""
                {"state":"OUTGOING_VERIFIED","accountTag":"000000000002","ok":true}
                """);
        assertThat(guarded.friendRequestObservation("501", true).state())
                .isEqualTo(ZaloLink.FriendRequestState.OUTGOING_VERIFIED);
        assertThat(requests).containsExactly("GET /status", "GET /friend-requests/status?uid=501&verifyDirection=true");
        assertThat(accountTags).containsExactly(null, tag);
        assertThat(bodies).containsExactly("", "");
    }

    @Test
    void docLoiDoiChieuChiGiuMaDaBietVaKhongGiuDuLieuNguoiDung() {
        for (String code : List.of("Z114", "NO_INVITE", "NOT_ACTIVE")) {
            reply.set("{\"ok\":false,\"code\":\"" + code + "\"}");
            var result = gateway.friendRequestObservation("501");
            assertThat(result.state()).isEqualTo(ZaloLink.FriendRequestState.UNAVAILABLE);
            assertThat(result.reasonCode()).isEqualTo(code);
        }
        for (String invalid : List.of("{}", "not-json", "{\"ok\":false,\"code\":\"NGUYEN_VAN_123456789\"}",
                "{\"ok\":true,\"state\":\"OTHER\"}")) {
            reply.set(invalid);
            assertThat(gateway.friendRequestObservation("501").reasonCode()).as(invalid).isEqualTo("BAD_RESPONSE");
        }
        reply.set("{\"ok\":true,\"state\":\"NONE\",\"code\":\"Z114\"}");
        assertThat(gateway.friendRequestObservation("501").reasonCode()).isNull();
        httpStatus = 404;
        assertThat(gateway.friendRequestObservation("501").reasonCode()).isEqualTo("UNSUPPORTED");
        assertThat(gateway.friendRequestObservation("501&uid=502").reasonCode()).isEqualTo("BAD_INPUT");
    }

    @Test
    void phanBietSaiTaiKhoanVoiCauNoiKhongTruyCapDuoc() {
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> "000000000002", true);
        reply.set("{\"accountTag\":\"000000000099\"}");
        assertThat(guarded.friendRequestObservation("501").reasonCode()).isEqualTo("ACCOUNT_MISMATCH");
        assertThat(requests).containsExactly("GET /status");
        server.stop(0);
        assertThat(guarded.friendRequestObservation("501").reasonCode()).isEqualTo("BRIDGE_DOWN");
    }

    @Test
    void trangThaiDocDuocVaGuiKhoaChung() {
        reply.set("""
                {"state":"LISTENING","tripReason":null,"accountOk":true,"lastEventAt":"2026-11-22T03:00:00Z",
                 "sessionSince":"2026-11-22T01:00:00Z","detail":null}""");
        var st = gateway.status();
        assertThat(st.state()).isEqualTo(ZaloGateway.State.LISTENING);
        assertThat(st.accountOk()).isTrue();
        assertThat(st.lastEventAt()).isNotNull();
        assertThat(keys).containsExactly("khoa-chung");
        assertThat(requests).containsExactly("GET /status");
    }

    @Test
    void accountTagIsRequiredBeforeReadingOrActingOnAnAdditionalBridge() {
        var pin = new AtomicReference<String>();
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung", pin::get, true);
        reply.set("{\"state\":\"LISTENING\",\"accountOk\":true,\"accountTag\":\"000000000002\"}");
        assertThat(guarded.status().accountOk()).isTrue();
        assertThat(guarded.logout()).isFalse();
        assertThat(requests).containsExactly("GET /status");

        pin.set("000000000001");
        assertThat(guarded.status().accountOk()).isFalse();
        assertThat(guarded.logout()).isFalse();
        assertThat(requests).containsOnly("GET /status");

        pin.set("000000000002");
        guarded.logout();
        assertThat(requests).endsWith("GET /status", "POST /session/logout");
    }

    @Test
    void haltAfterIdentityPreflightBlocksWritesAndAllowsRecovery() {
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> "000000000002", true, () -> null, () -> !requests.isEmpty());
        reply.set("{\"state\":\"LISTENING\",\"accountTag\":\"000000000002\",\"ok\":true}");

        assertThat(guarded.sendByUid(ZaloMessenger.Kind.INVITE, "123", "Tin 1").notSent()).isTrue();
        assertThat(requests).containsExactly("GET /status");
        assertThat(guarded.resume()).isTrue();
        assertThat(requests).endsWith("GET /status", "POST /session/resume");
    }

    @Test
    void replyRechecksEligibilityAfterAccountTagPreflight() {
        var halted = new java.util.concurrent.atomic.AtomicBoolean();
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> "000000000002", true, () -> null, halted::get);
        reply.set("{\"state\":\"LISTENING\",\"accountTag\":\"000000000002\",\"outcome\":\"OK\"}");

        var blocked = guarded.sendReply("123", "Dạ vâng", requests::isEmpty, false);
        assertThat(blocked).isEqualTo(ZaloMessenger.replyNoLongerEligible());
        assertThat(requests).containsExactly("GET /status");
        var stopped = guarded.sendReply("123", "Dạ vâng", () -> {
            halted.set(true);
            return true;
        }, false);
        assertThat(stopped.notSent()).isTrue();
        assertThat(requests).containsExactly("GET /status", "GET /status");
        halted.set(false);
        assertThat(guarded.sendReply("123", "Dạ vâng", () -> true, false).result()).isEqualTo(ZaloMessenger.Result.OK);
        assertThat(requests).endsWith("GET /status", "POST /messages");
    }

    @Test
    void chiNhoCauNoiKiemNguoiThatKhiBatVaTuChoiLaChuaGui() {
        reply.set("{\"outcome\":\"OK\"}");
        gateway.sendReply("123", "Dạ vâng", () -> true, false);
        assertThat(bodies.getLast()).doesNotContain("skipIfHumanSpoke");

        for (String code : List.of("HUMAN_REPLIED", "HUMAN_CHECK_FAILED")) {
            reply.set("{\"outcome\":\"PERSON_ERROR\",\"code\":\"" + code + "\"}");
            var sent = gateway.sendReply("123", "Dạ vâng", () -> true, true);
            assertThat(bodies.getLast()).contains("\"skipIfHumanSpoke\":true");
            assertThat(sent.code()).isEqualTo(code);
            assertThat(sent.notSent()).isTrue();
        }
    }

    @Test
    void enrollmentRejectsThePrimaryBridgeBeforeStartingQr() {
        String primary = "000000000001";
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> null, true, () -> primary);
        reply.set("{\"state\":\"LISTENING\",\"accountTag\":\"000000000001\"}");
        guarded.startLogin();
        assertThat(requests).containsExactly("GET /status");

        reply.set("{\"state\":\"LOGIN_REQUIRED\",\"accountTag\":\"000000000002\"}");
        guarded.startLogin();
        assertThat(requests).endsWith("GET /status", "POST /session/login");
    }

    @Test
    void trangThaiLaHoacKhongNoiDuocThiLaKhongGoiDuoc() {
        reply.set("{\"state\":\"SOMETHING_NEW\"}");
        assertThat(gateway.status().state()).isEqualTo(ZaloGateway.State.UNREACHABLE);
        httpStatus = 500;
        assertThat(gateway.status().state()).isEqualTo(ZaloGateway.State.UNREACHABLE);
        server.stop(0);
        assertThat(gateway.status().state()).isEqualTo(ZaloGateway.State.UNREACHABLE);
    }

    @Test
    void suKienDocDuocBoSuKienHongVaSapTheoSo() {
        reply.set("""
                {"events":[
                  {"seq":7,"uid":"123456","phone":"84912345678","at":"2026-11-22T03:00:00Z"},
                  {"seq":5,"uid":"654321","phone":null,"at":"2026-11-22T02:00:00Z"},
                  {"seq":9,"uid":"abc; DROP","phone":null,"at":"2026-11-22T02:00:00Z"},
                  {"uid":"111","phone":null}
                ]}""");
        var events = gateway.friendEvents(4);
        assertThat(requests).containsExactly("GET /events?after=4");
        assertThat(events).extracting(ZaloGateway.FriendEvent::seq).containsExactly(5L, 7L);
        assertThat(events.get(1).phone()).isEqualTo("84912345678");
        assertThat(events.get(0).phone()).isNull();
    }

    @Test
    void themVaoNhomGuiDungDuongDanVaBody() {
        reply.set("{\"outcome\":\"OK\"}");
        var r = gateway.addToGroup("123456", "987654");
        assertThat(r.outcome()).isEqualTo(ZaloGateway.Outcome.OK);
        assertThat(requests).containsExactly("POST /groups/987654/members");
        assertThat(bodies).containsExactly("{\"uid\":\"123456\"}");
    }

    @Test
    void maKhongPhaiChuSoThiKhongGoiGiHet() {
        for (String bad : new String[]{"12a", "", "../x", "1 2", "12345678901234567890123456789012345", null}) {
            assertThat(gateway.addToGroup(bad, "1").outcome()).isEqualTo(ZaloGateway.Outcome.PERSON_ERROR);
            assertThat(gateway.addToGroup("1", bad).outcome()).isEqualTo(ZaloGateway.Outcome.PERSON_ERROR);
        }
        assertThat(requests).isEmpty();
    }

    @Test
    void ketQuaLaHoacHttpLoiLaLoiHeThongCauNoiTatLaKhongGoiDuoc() {
        reply.set("{\"outcome\":\"MAYBE\"}");
        assertThat(gateway.addToGroup("1", "2").outcome()).isEqualTo(ZaloGateway.Outcome.SYSTEM_ERROR);
        httpStatus = 502;
        assertThat(gateway.addToGroup("1", "2").outcome()).isEqualTo(ZaloGateway.Outcome.SYSTEM_ERROR);
        server.stop(0);
        assertThat(gateway.addToGroup("1", "2").outcome()).isEqualTo(ZaloGateway.Outcome.UNREACHABLE);
    }

    @Test
    void cauNoiKhongDuocTuNoiLaChuaChamZaloVaTrangThaiChiGiuMaAnToan() {
        reply.set("{\"outcome\":\"UNREACHABLE\"}");
        var r = gateway.addToGroup("1", "2");
        assertThat(r.outcome()).isEqualTo(ZaloGateway.Outcome.SYSTEM_ERROR);
        assertThat(r.code()).isEqualTo("BAD_REPLY");
        reply.set("{\"state\":\"TRIPPED\",\"tripReason\":\"RESTRICTED:VERIFY\",\"detail\":\"0912 345 678\"}");
        var st = gateway.status();
        assertThat(st.tripReason()).isEqualTo("RESTRICTED:VERIFY");
        assertThat(ZaloAutoSettings.haltsAllAccounts(ZaloAutoService.bridgeTripReason(st))).isTrue();
        assertThat(st.detail()).isEqualTo("0912345678");
        reply.set("{\"state\":\"TRIPPED\",\"tripReason\":\"RESTRICTED:Z1 Nguyen Van A\"}");
        assertThat(gateway.status().tripReason()).isEqualTo("RESTRICTED");
    }

    @Test
    void maLoiChiGomChuSoGach() {
        reply.set("{\"outcome\":\"PERSON_ERROR\",\"code\":\"Nguyen Van A 0912345678\"}");
        var r = gateway.addToGroup("1", "2");
        assertThat(r.code()).isEqualTo("NguyenVanA0912345678".substring(0, Math.min(40, 20)));
        assertThat(r.code()).doesNotContain(" ");
    }

    @Test
    void phienQrDangXuatDungMoLai() {
        reply.set("{\"state\":\"WAITING_SCAN\",\"qr\":\"" + Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}) + "\"}");
        var login = gateway.startLogin();
        assertThat(login.state()).isEqualTo(ZaloSession.LoginState.WAITING_SCAN);
        assertThat(login.qrPng()).containsExactly(1, 2, 3);
        assertThat(requests).containsExactly("POST /session/login");
        reply.set("{\"ok\":true}");
        assertThat(gateway.stop()).isTrue();
        assertThat(gateway.resume()).isTrue();
        assertThat(gateway.logout()).isTrue();
        assertThat(requests).contains("POST /session/stop", "POST /session/resume", "POST /session/logout");
        reply.set("{\"ok\":false}");
        assertThat(gateway.stop()).isFalse();
    }

    @Test
    void maTaiKhoanVuaQuetChiNhanKhiSaiTaiKhoanVaChiLaChuSo() {
        reply.set("{\"state\":\"ACCOUNT_MISMATCH\",\"scannedId\":\"123456789\"}");
        assertThat(gateway.loginStatus().scannedId()).isEqualTo("123456789");
        reply.set("{\"state\":\"ACCOUNT_MISMATCH\",\"scannedId\":\"<script>1</script>\"}");
        assertThat(gateway.loginStatus().scannedId()).isNull();
        reply.set("{\"state\":\"WAITING_SCAN\",\"scannedId\":\"123456789\"}");
        assertThat(gateway.loginStatus().scannedId()).isNull();
    }

    @Test
    void danhSachNhomDocDuocBoDongHongVaKhongLoMaLa() {
        reply.set("""
                {"ok":true,"groups":[
                  {"id":"222","name":"Nhóm B","members":3,"adminOnlyAdd":true,"isAdmin":false},
                  {"id":"x; DROP","name":"Hỏng","members":1},
                  {"id":"111","name":"nhóm a","members":7,"adminOnlyAdd":false,"isAdmin":true}]}""");
        ZaloSession.GroupList l = gateway.listGroups();
        assertThat(requests).containsExactly("GET /groups");
        assertThat(keys).containsExactly("khoa-chung");
        assertThat(l.ok()).isTrue();
        assertThat(l.groups()).extracting(ZaloSession.ZaloGroup::id).containsExactly("111", "222");
        assertThat(l.groups().get(1).adminOnlyAdd()).isTrue();
        reply.set("{\"ok\":false,\"code\":\"LOGIN_REQUIRED\"}");
        assertThat(gateway.listGroups().code()).isEqualTo("LOGIN_REQUIRED");
        httpStatus = 500;
        assertThat(gateway.listGroups().code()).isEqualTo("LIST_FAILED");
    }

    // ---------- POST /messages (D18) ----------

    @Test
    void guiTinGuiDungDuongDanBodyVaDocKetQua() {
        reply.set("{\"outcome\":\"OK\",\"uid\":\"123456\",\"name\":\"Bố Bin\"}");
        var r = gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "Xin chào");
        assertThat(r.zaloName()).isEqualTo("Bố Bin");
        assertThat(r.result()).isEqualTo(ZaloMessenger.Result.OK);
        assertThat(r.uid()).isEqualTo("123456");
        assertThat(r.notSent()).isFalse();
        assertThat(requests).containsExactly("POST /messages");
        assertThat(bodies.get(0)).contains("\"kind\":\"INVITE\"", "\"phone\":\"84912345678\"", "Xin chào");
        assertThat(keys).containsExactly("khoa-chung");

        reply.set("{\"outcome\":\"OK\"}");
        gateway.sendByUid(ZaloMessenger.Kind.LINK, "654321", "link");
        assertThat(bodies.get(1)).contains("\"kind\":\"LINK\"", "\"uid\":\"654321\"").doesNotContain("phone");
    }

    @Test
    void tinNhacChiTheoMaZaloVaCauNoiTuChoiThiLaChacChanChuaGui() {
        // tin nhắc không có đường theo số điện thoại: Adh từ chối trước khi gọi cầu nối
        var byPhone = gateway.sendByPhone(ZaloMessenger.Kind.FOLLOWUP2, "84912345678", "nhắc");
        assertThat(byPhone.result()).isEqualTo(ZaloMessenger.Result.PERSON_ERROR);
        assertThat(byPhone.notSent()).isTrue();
        assertThat(bodies).isEmpty();
        for (String code : new String[]{"NO_INVITE", "NO_PREVIOUS", "CUSTOMER_REPLIED"}) {
            reply.set("{\"outcome\":\"PERSON_ERROR\",\"code\":\"" + code + "\"}");
            var r = gateway.sendByUid(ZaloMessenger.Kind.FOLLOWUP3, "654321", "nhắc");
            assertThat(r.result()).isEqualTo(ZaloMessenger.Result.PERSON_ERROR);
            assertThat(r.notSent()).as(code).isTrue(); // cầu nối từ chối trước khi chạm Zalo
        }
        assertThat(bodies.get(0)).contains("\"kind\":\"FOLLOWUP3\"", "\"uid\":\"654321\"").doesNotContain("phone");
    }

    @Test
    void tinMauGuiTheoMaVaKhongTraLoiDuocThiLaChacChanChuaGui() {
        reply.set("{\"outcome\":\"PERSON_ERROR\",\"code\":\"NOT_REPLYABLE\"}");
        var r = gateway.sendByUid(ZaloMessenger.Kind.WELCOME, "654321", "chào");
        assertThat(r.result()).isEqualTo(ZaloMessenger.Result.PERSON_ERROR);
        assertThat(r.notSent()).isTrue(); // cầu nối từ chối trước khi chạm Zalo: không tính hạn mức, không làm nhảy cầu dao
        assertThat(bodies.get(0)).contains("\"kind\":\"WELCOME\"", "\"uid\":\"654321\"").doesNotContain("phone");
    }

    @Test
    void guiTinDauVaoSaiKhongGoiBoNoi() {
        assertThat(gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "abc", "x").code()).isEqualTo("BAD_PHONE");
        assertThat(gateway.sendByUid(ZaloMessenger.Kind.INVITE, "1; DROP", "x").code()).isEqualTo("BAD_ID");
        assertThat(requests).isEmpty();
    }

    @Test
    void biGioiHanTocDoLaChacChanChuaGuiVaCoThoiGianCho() {
        reply.set("{\"outcome\":\"RATE_LIMITED\",\"retryAfterSec\":45}");
        var r = gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x");
        assertThat(r.result()).isEqualTo(ZaloMessenger.Result.RATE_LIMITED);
        assertThat(r.notSent()).isTrue();
        assertThat(r.retryAfterSeconds()).isEqualTo(45);
    }

    @Test
    void maTuChoiTruocKhiChamZaloLaChuaGuiConLoiLaKhongBiet() {
        reply.set("{\"outcome\":\"SYSTEM_ERROR\",\"code\":\"BUSY\"}");
        assertThat(gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x").notSent()).isTrue();
        reply.set("{\"outcome\":\"SYSTEM_ERROR\",\"code\":\"NO_ACK\"}");
        assertThat(gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x").notSent()).isFalse();
        reply.set("{\"outcome\":\"RESTRICTED\",\"code\":\"MSG_LIMIT\"}");
        assertThat(gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x").notSent()).isTrue();
        reply.set("{\"outcome\":\"MOT_GI_LA\"}");
        var bad = gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x");
        assertThat(bad.result()).isEqualTo(ZaloMessenger.Result.SYSTEM_ERROR);
        assertThat(bad.notSent()).isFalse();
    }

    @Test
    void coBoNoiBaoUnreachableThiAdhKhongTinMaChiTuQuyet() {
        reply.set("{\"outcome\":\"UNREACHABLE\"}");
        var r = gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x");
        assertThat(r.result()).isEqualTo(ZaloMessenger.Result.SYSTEM_ERROR);
        assertThat(r.notSent()).isFalse();
    }

    @Test
    void boNoiSapLaChuaGuiNhungHong500LaKhongBiet() {
        server.stop(0);
        var down = gateway.sendByPhone(ZaloMessenger.Kind.INVITE, "84912345678", "x");
        assertThat(down.result()).isEqualTo(ZaloMessenger.Result.UNREACHABLE);
        assertThat(down.notSent()).isTrue();
    }

    // ---------- tạo nhóm (D19) ----------

    @Test
    void taoNhomGuiDungBodyVaDocKetQuaChiLayNguoiTrongDanhSach() {
        reply.set("""
                {"outcome":"OK","groupId":"9876","link":"https://zalo.me/g/abc","added":["111","999"],"failed":["222"],"deputy":"OK"}""");
        var r = gateway.createGroup("Áo điều hòa ADH - Miền Nam - 01", List.of("111", "222"), "333", null);
        assertThat(requests).containsExactly("POST /groups");
        assertThat(keys).containsExactly("khoa-chung");
        assertThat(bodies.getFirst()).contains("\"name\":\"Áo điều hòa ADH - Miền Nam - 01\"").contains("\"members\":[\"111\",\"222\"]").contains("\"deputy\":\"333\"");
        assertThat(r.outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.OK);
        assertThat(r.groupId()).isEqualTo("9876");
        assertThat(r.link()).isEqualTo("https://zalo.me/g/abc");
        assertThat(r.added()).containsExactly("111"); // "999" không nằm trong danh sách đã gửi: bỏ
        assertThat(r.failed()).containsExactly("222");
        assertThat(r.deputy()).isEqualTo("OK");
    }

    @Test
    void taoNhomDauVaoSaiThiKhongGoiCauNoi() {
        assertThat(gateway.createGroup("", List.of("111"), null, null).code()).isEqualTo("BAD_NAME");
        assertThat(gateway.createGroup("x", List.of(), null, null).code()).isEqualTo("BAD_MEMBERS");
        assertThat(gateway.createGroup("x", List.of("1; DROP"), null, null).code()).isEqualTo("BAD_MEMBERS");
        assertThat(gateway.createGroup("x", List.of("1", "2", "3", "4", "5", "6"), null, null).code()).isEqualTo("BAD_MEMBERS");
        assertThat(gateway.createGroup("x", List.of("111"), "abc", null).code()).isEqualTo("BAD_DEPUTY");
        assertThat(requests).isEmpty();
    }

    @Test
    void taoNhomPhanLoaiChuaTaoVaKhongBiet() {
        reply.set("{\"outcome\":\"RATE_LIMITED\",\"retryAfterSec\":120}");
        var limited = gateway.createGroup("x", List.of("111"), null, null);
        assertThat(limited.outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.RATE_LIMITED);
        assertThat(limited.notCreated()).isTrue();
        assertThat(limited.retryAfterSeconds()).isEqualTo(120);
        reply.set("{\"outcome\":\"RESTRICTED\",\"code\":\"GROUP_LIMIT\"}");
        assertThat(gateway.createGroup("x", List.of("111"), null, null).notCreated()).isTrue();
        reply.set("{\"outcome\":\"SYSTEM_ERROR\",\"code\":\"NO_ACK\"}");
        assertThat(gateway.createGroup("x", List.of("111"), null, null).notCreated()).isFalse();
        reply.set("{\"outcome\":\"OK\",\"groupId\":\"abc\"}"); // thiếu mã nhóm hợp lệ: nhóm có thể đã tạo, dừng
        var noId = gateway.createGroup("x", List.of("111"), null, null);
        assertThat(noId.outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR);
        assertThat(noId.notCreated()).isFalse();
        reply.set("{\"outcome\":\"UNREACHABLE\"}"); // cầu nối không được tự nói "không nối được"
        assertThat(gateway.createGroup("x", List.of("111"), null, null).outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR);
        server.stop(0);
        var down = gateway.createGroup("x", List.of("111"), null, null);
        assertThat(down.outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.UNREACHABLE);
        assertThat(down.notCreated()).isTrue();
    }

    @Test
    void taoNhomLinkLaThiBoVaPhoNhomLaThiLaKhong() {
        reply.set("{\"outcome\":\"OK\",\"groupId\":\"9876\",\"link\":\"http://x\",\"added\":[],\"failed\":[\"111\"],\"deputy\":\"lạ\"}");
        var r = gateway.createGroup("x", List.of("111"), null, null);
        assertThat(r.link()).isNull();
        assertThat(r.deputy()).isEqualTo("NONE");
    }

    @Test
    void taoNhomDocMaLoiPhoNhomChiKhiLoi() {
        reply.set("{\"outcome\":\"OK\",\"groupId\":\"9876\",\"added\":[\"111\"],\"failed\":[],\"deputy\":\"FAILED\",\"deputyCode\":\"Z118\"}");
        var r = gateway.createGroup("x", List.of("111"), "900", null);
        assertThat(r.deputy()).isEqualTo("FAILED");
        assertThat(r.deputyCode()).isEqualTo("Z118");
        reply.set("{\"outcome\":\"OK\",\"groupId\":\"9876\",\"added\":[\"111\"],\"failed\":[],\"deputy\":\"OK\",\"deputyCode\":\"Z118\"}");
        assertThat(gateway.createGroup("x", List.of("111"), "900", null).deputyCode()).isNull();
    }

    @Test
    void datLaiPhoNhomGuiDungDuongVaPhanLoai() {
        assertThat(gateway.setDeputy("abc", "900").code()).isEqualTo("BAD_ID");
        assertThat(gateway.setDeputy("9876", "9; rm").code()).isEqualTo("BAD_ID");
        assertThat(requests).isEmpty();
        reply.set("{\"outcome\":\"OK\",\"deputy\":\"OK\"}");
        assertThat(gateway.setDeputy("9876", "900").ok()).isTrue();
        assertThat(requests).containsExactly("POST /groups/9876/deputy");
        assertThat(bodies.getFirst()).isEqualTo("{\"uid\":\"900\"}");
        reply.set("{\"outcome\":\"OK\",\"deputy\":\"FAILED\",\"code\":\"Z118\"}");
        var failed = gateway.setDeputy("9876", "900");
        assertThat(failed.ok()).isFalse();
        assertThat(failed.code()).isEqualTo("Z118");
        reply.set("{\"outcome\":\"RATE_LIMITED\"}");
        assertThat(gateway.setDeputy("9876", "900").outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.RATE_LIMITED);
        reply.set("{\"outcome\":\"UNREACHABLE\"}");
        assertThat(gateway.setDeputy("9876", "900").outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.SYSTEM_ERROR);
        server.stop(0);
        assertThat(gateway.setDeputy("9876", "900").outcome()).isEqualTo(ZaloGroupMaker.GroupOutcome.UNREACHABLE);
    }

    @Test
    void datPhoNhomKhiVaiTroChuaRoGuiCoDauTaiKhoanVaCoRoRang() {
        assertThat(gateway.reconcileDeputyUnknownRole("9876", "900", null, () -> true).code()).isEqualTo("ACCOUNT_UNVERIFIED");
        assertThat(gateway.reconcileDeputyUnknownRole("9876", "900", "bad", () -> true).code()).isEqualTo("ACCOUNT_UNVERIFIED");
        assertThat(requests).isEmpty();
        var guarded = new ZcaBridgeGateway("http://127.0.0.1:" + server.getAddress().getPort(), "khoa-chung",
                () -> "0123456789ab", true);
        reply.set("{\"outcome\":\"OK\",\"deputy\":\"OK\",\"accountTag\":\"0123456789ab\"}");
        assertThat(guarded.reconcileDeputyUnknownRole("9876", "900", "0123456789ab", () -> true).ok()).isTrue();
        assertThat(requests).contains("POST /groups/9876/deputy");
        String sent = bodies.get(requests.indexOf("POST /groups/9876/deputy"));
        assertThat(sent).contains("\"alreadyMember\":false").contains("\"allowUnknownRole\":true");
        // đường đối chiếu thường không bao giờ mang cờ này
        bodies.clear();
        requests.clear();
        guarded.reconcileDeputy("9876", "900", false, "0123456789ab", () -> true);
        assertThat(bodies.get(requests.indexOf("POST /groups/9876/deputy"))).doesNotContain("allowUnknownRole");
    }

    // ---------- tra người để xác nhận mẹ (D19) ----------

    private static final String AVATAR = "data:image/png;base64,iVBORw0KGgo=";

    @Test
    void traNguoiGuiDungSoVaDocTenAnhHopLe() {
        reply.set("{\"outcome\":\"OK\",\"uid\":\"900\",\"name\":\"Mẹ\\u0007 Lan\",\"avatar\":\"" + AVATAR + "\"}");
        var r = gateway.findByPhone("84900000009");
        assertThat(requests).containsExactly("POST /people/lookup");
        assertThat(keys).containsExactly("khoa-chung");
        assertThat(bodies.getFirst()).isEqualTo("{\"phone\":\"84900000009\"}");
        assertThat(r.result()).isEqualTo(ZaloPersonFinder.FindResult.OK);
        assertThat(r.uid()).isEqualTo("900");
        assertThat(r.name()).isEqualTo("Mẹ  Lan");
        assertThat(r.avatar()).isEqualTo(AVATAR);
    }

    @Test
    void traNguoiBoAnhLaVaKhongNhanMaSai() {
        reply.set("{\"outcome\":\"OK\",\"uid\":\"900\",\"name\":\"A\",\"avatar\":\"https://evil.example/x.png\"}");
        assertThat(gateway.findByPhone("84900000009").avatar()).isNull(); // chỉ nhận ảnh nhỏ dạng data URI, không mở nguồn ngoài
        reply.set("{\"outcome\":\"OK\",\"uid\":\"9;x\",\"name\":\"A\"}");
        assertThat(gateway.findByPhone("84900000009").result()).isEqualTo(ZaloPersonFinder.FindResult.SYSTEM_ERROR);
        reply.set("{\"outcome\":\"UNREACHABLE\"}"); // cầu nối không được tự nói "không nối được"
        assertThat(gateway.findByPhone("84900000009").result()).isEqualTo(ZaloPersonFinder.FindResult.SYSTEM_ERROR);
        reply.set("{\"outcome\":\"PERSON_ERROR\",\"code\":\"NOT_FOUND\"}");
        var nf = gateway.findByPhone("84900000009");
        assertThat(nf.result()).isEqualTo(ZaloPersonFinder.FindResult.PERSON_ERROR);
        assertThat(nf.code()).isEqualTo("NOT_FOUND");
        reply.set("{\"outcome\":\"RATE_LIMITED\",\"retryAfterSec\":1800}");
        assertThat(gateway.findByPhone("84900000009").retryAfterSeconds()).isEqualTo(1800);
    }

    @Test
    void traNguoiSoSaiKhongGoiCauNoiVaCauNoiTatThiUnreachable() {
        assertThat(gateway.findByPhone("12").code()).isEqualTo("BAD_PHONE");
        assertThat(gateway.findByPhone("84; DROP").code()).isEqualTo("BAD_PHONE");
        assertThat(gateway.findByPhone(null).code()).isEqualTo("BAD_PHONE");
        assertThat(requests).isEmpty();
        server.stop(0);
        assertThat(gateway.findByPhone("84900000009").result()).isEqualTo(ZaloPersonFinder.FindResult.UNREACHABLE);
    }

    @Test
    void tinRiengDocTheoSoThuTuVaBoTinHong() {
        reply.set("""
                {"enabled":true,"messages":[
                 {"seq":12,"uid":"7001","text":"hai","at":"2026-11-22T03:00:02Z","name":"Bố Bin"},
                 {"seq":11,"uid":"7001","text":"một","at":"2026-11-22T03:00:01Z"},
                 {"seq":13,"uid":"abc","text":"mã sai","at":"2026-11-22T03:00:03Z"},
                 {"seq":14,"uid":"7002","text":"   ","at":"2026-11-22T03:00:04Z"},
                 {"uid":"7003","text":"thiếu seq"}]}""");
        var pull = gateway.inbound(10);
        assertThat(pull.ok()).isTrue();
        var got = pull.messages();
        assertThat(requests).containsExactly("GET /inbox?after=10");
        assertThat(keys).containsExactly("khoa-chung");
        assertThat(got).extracting(ZaloInboxReader.Inbound::seq).containsExactly(11L, 12L);
        assertThat(got).extracting(ZaloInboxReader.Inbound::text).containsExactly("một", "hai");
        assertThat(got).extracting(ZaloInboxReader.Inbound::zaloName).containsExactly(null, "Bố Bin");
    }

    @Test
    void tinKhongPhaiChuThanhDongCoDinhVaLoaiLaBiBo() {
        reply.set("""
                {"enabled":true,"messages":[
                 {"seq":1,"uid":"7001","text":"","media":"ANH","at":"2026-11-22T03:00:01Z"},
                 {"seq":2,"uid":"7001","text":"chữ cầu nối gửi kèm bị bỏ","media":"NHAN_DAN","at":"2026-11-22T03:00:02Z"},
                 {"seq":3,"uid":"7001","text":"","media":"LA_HOAC","at":"2026-11-22T03:00:03Z"}]}""");
        var got = gateway.inbound(0).messages();
        assertThat(got).extracting(ZaloInboxReader.Inbound::text).containsExactly("[Khách gửi ảnh]", "[Khách gửi nhãn dán]");
        assertThat(got).allMatch(m -> ZaloInboxReader.Media.isPlaceholder(m.text()));
    }

    @Test
    void tinRiengTatHoacLoiThiRong() {
        // tắt hay lỗi đều KHÔNG được coi là "không có tin mới": ok=false (ADR-0003 mục 5.2)
        reply.set("{\"enabled\":false,\"messages\":[{\"seq\":1,\"uid\":\"7001\",\"text\":\"x\"}]}");
        assertThat(gateway.inbound(0)).isEqualTo(ZaloInboxReader.Pull.failed());
        httpStatus = 500;
        reply.set("{\"error\":\"internal\"}");
        assertThat(gateway.inbound(0)).isEqualTo(ZaloInboxReader.Pull.failed());
        reply.set("không phải json");
        httpStatus = 200;
        assertThat(gateway.inbound(0)).isEqualTo(ZaloInboxReader.Pull.failed());
        reply.set("{\"enabled\":true,\"messages\":[]}");
        assertThat(gateway.inbound(0)).isEqualTo(ZaloInboxReader.Pull.of(java.util.List.of()));
    }

    @Test
    void tinRiengQuaDaiBiCatCon500() {
        reply.set("{\"enabled\":true,\"messages\":[{\"seq\":1,\"uid\":\"7001\",\"text\":\"" + "a".repeat(800) + "\"}]}");
        assertThat(gateway.inbound(0).messages().get(0).text()).hasSize(500);
    }
}
