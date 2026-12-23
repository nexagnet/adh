package vn.shop.crm.zalo;

import java.time.Instant;
import java.util.List;

/**
 * Giao diện duy nhất giữa Adh và Zalo (D16, ADR-0002 mục 3.1). Chỉ có BA việc, và cố ý không có hàm nào khác:
 * báo trạng thái, đọc sự kiện "đã thành bạn", thêm MỘT người vào MỘT nhóm. Không có gửi tin, gửi lời mời kết bạn,
 * tra số hàng loạt hay lệnh tùy ý. Mọi thứ còn lại của Adh không biết thư viện nào nằm bên dưới.
 */
public interface ZaloGateway {

    enum State {
        /** Chưa bật hoặc chưa cấu hình: không có cầu nối. */
        DISABLED,
        /** Gọi không tới cầu nối (chưa chạy, mạng nội bộ lỗi). Không phải lỗi của Zalo. */
        UNREACHABLE,
        /** Chưa có phiên Zalo hoặc phiên hết hạn/bị đăng xuất: cần người quét QR. */
        LOGIN_REQUIRED,
        CONNECTING,
        LISTENING,
        /** Cầu nối tự dừng (cầu dao phía cầu nối) và đang không làm gì. {@code tripReason} nói vì sao. */
        TRIPPED,
        /** Cầu nối được yêu cầu dừng, còn giữ phiên nhưng không nghe. */
        STOPPED
    }

    /**
     * @param tripReason  lý do cầu nối tự dừng, nếu có (mã ngắn, không chứa dữ liệu khách)
     * @param accountOk   tài khoản đang đăng nhập có đúng là tài khoản phụ đã khai báo không (null = chưa biết)
     * @param lastEventAt lần cuối nhận được một sự kiện kết bạn
     * @param accountTag  dấu băm ngắn của tài khoản phụ đang dùng (không phải mã Zalo; null = chưa biết): để biết mã của mẹ tra ra thuộc tài khoản nào
     */
    record Status(State state, String tripReason, Boolean accountOk, Instant lastEventAt, Instant sessionSince,
                  String detail, String accountTag, boolean friendReconcileAvailable) {
        public Status(State state, String tripReason, Boolean accountOk, Instant lastEventAt, Instant sessionSince,
                      String detail, String accountTag) {
            this(state, tripReason, accountOk, lastEventAt, sessionSince, detail, accountTag, false);
        }

        public Status(State state, String tripReason, Boolean accountOk, Instant lastEventAt, Instant sessionSince, String detail) {
            this(state, tripReason, accountOk, lastEventAt, sessionSince, detail, null);
        }

        public static Status of(State state) {
            return new Status(state, null, null, null, null, null, null);
        }

        public boolean listening() {
            return state == State.LISTENING;
        }
    }

    /**
     * Một lần ai đó thành bạn của tài khoản phụ (loại ADD). Chỉ có mã Zalo; số điện thoại chỉ có khi người đó cho phép
     * (đo thật: khoảng 5/32 bạn hiện số), tên KHÔNG có. Bộ nối chỉ hỏi số của đúng mã này, không dò người khác.
     *
     * @param seq số thứ tự tăng dần do cầu nối cấp; Adh nhớ số lớn nhất đã nhận và hỏi tiếp từ đó
     */
    record FriendEvent(long seq, String uid, String phone, Instant at) {
    }

    enum Outcome {
        OK,
        /** Lỗi riêng người này (đã ở trong nhóm, bị chặn, nhóm đầy, nhóm chỉ quản trị viên được thêm...). Không làm cầu dao nhảy. */
        PERSON_ERROR,
        /** Lỗi của CẢ NHÓM khi thêm người (nhóm không còn, mình không đủ quyền...); chỉ có ở việc thêm vào nhóm. Không làm cầu dao nhảy ngay: Adh tạm dừng nhóm đó. */
        GROUP_ERROR,
        /** Phiên hết hạn/bị đăng xuất: dừng, cần quét QR. */
        SESSION_LOST,
        /** Zalo yêu cầu xác minh/captcha hoặc báo hạn chế, hoặc chạm trần của chính cầu nối: dừng ngay. */
        RESTRICTED,
        /** Mọi lỗi cấp hệ thống không nhận ra, kể cả không biết kết quả (hết giờ chờ): thất bại kín, dừng ngay. */
        SYSTEM_ERROR,
        /** Chưa gọi được tới Zalo (cầu nối không chạy). Chưa chạm Zalo nên không tính hạn mức, không dừng. */
        UNREACHABLE
    }

    record AddResult(Outcome outcome, String code) {
        public static AddResult ok() {
            return new AddResult(Outcome.OK, null);
        }

        public static AddResult of(Outcome outcome, String code) {
            return new AddResult(outcome, code);
        }
    }

    /** Trạng thái hiện tại. Không bao giờ ném lỗi: không gọi được thì trả {@link State#UNREACHABLE}. */
    Status status();

    /** Các sự kiện kết bạn có số thứ tự lớn hơn {@code afterSeq}, theo thứ tự tăng dần. Rỗng nếu không có hoặc không gọi được. */
    List<FriendEvent> friendEvents(long afterSeq);

    /**
     * Mã Zalo của khách (đã nhận Tin 1 từ chính bộ nối) vừa tự gửi lời mời kết bạn tới tài khoản phụ và chưa được nhận (25/11/2026). Chỉ ĐỌC từ bộ nhớ của bộ nối,
     * không gọi Zalo. Rỗng nếu không có hoặc không gọi được. Chỉ {@link ZaloFriendAcceptSender} dùng.
     */
    List<String> incomingRequests();

    /**
     * Kết quả đối chiếu bạn bè (24/11/2026, chủ shop duyệt, CHỈ ĐỌC). {@code friends} chỉ gồm những mã Adh đã hỏi mà đang là bạn của tài khoản phụ.
     * {@code ok = false}: chưa đối chiếu được (mã lý do ngắn, không chứa dữ liệu khách); không phải lỗi của Zalo và không làm cầu dao nhảy.
     * {@code names} (23/12/2026): mã -> tên hiển thị Zalo của những người trong {@code friends}, từ cùng lần đọc; cầu nối bản cũ thì rỗng. Không vào log.
     */
    record FriendCheck(boolean ok, String code, List<String> friends, java.util.Map<String, String> names) {
        public static FriendCheck failed(String code) {
            return new FriendCheck(false, code, List.of(), java.util.Map.of());
        }

        public static FriendCheck of(List<String> friends) {
            return of(friends, java.util.Map.of());
        }

        public static FriendCheck of(List<String> friends, java.util.Map<String, String> names) {
            return new FriendCheck(true, null, List.copyOf(friends), java.util.Map.copyOf(names));
        }
    }

    /**
     * Trong số các mã Zalo đã hỏi (tối đa 500, đều là khách đã nhận Tin 1), mã nào đã là bạn của tài khoản phụ. Chỉ đọc: không gửi, không
     * nhận lời mời, không lưu danh sách bạn; người không nằm trong danh sách hỏi không bao giờ được trả về. Không bao giờ ném lỗi.
     */
    FriendCheck friendsAmong(List<String> uids);

    /** Một lần gửi Tin 1 không rõ kết quả: mã lời mời và khoảng giờ mà tin (nếu đã đi) phải nằm trong. */
    record SentWindow(long id, java.time.Instant from, java.time.Instant to) {
    }

    /**
     * Kết quả đối chiếu tin đã gửi (29/11/2026, chủ shop duyệt, CHỈ ĐỌC). {@code found} là các mã lời mời mà lịch sử trò chuyện có tin do CHÍNH tài khoản phụ gửi
     * trong cửa sổ giờ. {@code complete = false}: chưa đọc tới cửa sổ cũ nhất, nên việc không thấy KHÔNG có nghĩa là chưa gửi. Không có mã người hay nội dung.
     */
    record SentHistory(boolean ok, String code, boolean complete, java.util.Set<Long> found, java.util.Set<Long> covered) {
        /** {@code covered}: cửa sổ mà lịch sử đã đọc tới trước giờ bắt đầu, nên không thấy tin nghĩa là chưa gửi dù {@code complete = false}. {@code null} = chỉ dựa vào {@code complete}. */
        public SentHistory(boolean ok, String code, boolean complete, java.util.Set<Long> found) {
            this(ok, code, complete, found, null);
        }

        public boolean covers(long windowId) {
            return complete || (covered != null && covered.contains(windowId));
        }

        public static SentHistory failed(String code) {
            return new SentHistory(false, code, false, java.util.Set.of(), null);
        }
    }

    /** Hỏi lịch sử tin đã gửi cho tối đa 50 cửa sổ giờ. Chỉ đọc: không gửi, không đăng nhập thêm; không bao giờ ném lỗi. */
    SentHistory sentHistory(List<SentWindow> windows);

    /** Thêm một người đã là bạn vào một nhóm (mã nhóm Zalo). Không bao giờ ném lỗi; mọi kết quả nằm trong {@link AddResult}. */
    AddResult addToGroup(String uid, String zaloGroupId);

    record SharedGroupTarget(long attemptId, long invitationId, long groupId, long accountId,
                             String uid, String bridgeGroupId, String accountTag, long revision) {
        @Override
        public String toString() {
            return "SharedGroupTarget[attemptId=" + attemptId + ", invitationId=" + invitationId
                    + ", groupId=" + groupId + ", accountId=" + accountId + "]";
        }
    }

    default AddResult addSharedGroupMember(SharedGroupTarget target) {
        return AddResult.of(Outcome.UNREACHABLE, "SHARED_GROUP_UNSUPPORTED");
    }
}
