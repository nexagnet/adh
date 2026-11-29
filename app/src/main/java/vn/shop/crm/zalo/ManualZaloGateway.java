package vn.shop.crm.zalo;

import java.util.List;

/**
 * Bản mặc định: KHÔNG làm gì và không gọi gì ra ngoài. Khi bộ nối tắt, luồng D13/D15 vẫn là bán tự động:
 * người cầm tài khoản phụ nhắn, kết bạn và thêm vào nhóm bằng tay rồi bấm đánh dấu trên trang quản trị.
 */
public class ManualZaloGateway implements ZaloLink {

    @Override
    public Status status() {
        return Status.of(State.DISABLED);
    }

    @Override
    public List<FriendEvent> friendEvents(long afterSeq) {
        return List.of();
    }

    @Override
    public FriendCheck friendsAmong(List<String> uids) {
        return FriendCheck.failed("DISABLED");
    }

    @Override
    public SentHistory sentHistory(List<SentWindow> windows) {
        return SentHistory.failed("DISABLED");
    }

    @Override
    public AddResult addToGroup(String uid, String zaloGroupId) {
        return AddResult.of(Outcome.UNREACHABLE, "DISABLED");
    }

    @Override
    public GroupList listGroups() {
        return GroupList.failed("DISABLED");
    }

    @Override
    public Login startLogin() {
        return Login.of(LoginState.IDLE);
    }

    @Override
    public Login loginStatus() {
        return Login.of(LoginState.IDLE);
    }

    @Override
    public boolean logout() {
        return false;
    }

    @Override
    public boolean stop() {
        return false;
    }

    @Override
    public boolean resume() {
        return false;
    }

    @Override
    public Sent sendByPhone(Kind kind, String phoneDigits, String text) {
        return Sent.of(Result.UNREACHABLE, "DISABLED", true);
    }

    @Override
    public Sent sendByUid(Kind kind, String uid, String text) {
        return Sent.of(Result.UNREACHABLE, "DISABLED", true);
    }

    @Override
    public Sent sendFriendRequest(String uid, String text) {
        return Sent.of(Result.UNREACHABLE, "DISABLED", true);
    }

    @Override
    public List<String> incomingRequests() {
        return List.of();
    }

    @Override
    public Sent acceptFriendRequest(String uid) {
        return Sent.of(Result.UNREACHABLE, "DISABLED", true);
    }

    @Override
    public Sent undoFriendRequest(String uid) {
        return Sent.of(Result.UNREACHABLE, "DISABLED", true);
    }

    @Override
    public Created createGroup(String name, java.util.List<String> memberUids, String deputyUid, String welcome) {
        return Created.of(ZaloGroupMaker.GroupOutcome.UNREACHABLE, "DISABLED", true);
    }

    @Override
    public DeputyResult setDeputy(String groupId, String deputyUid) {
        return DeputyResult.of(ZaloGroupMaker.GroupOutcome.UNREACHABLE, "DISABLED");
    }

    @Override
    public Found findByPhone(String phoneDigits) {
        return Found.of(FindResult.UNREACHABLE, "DISABLED");
    }

    @Override
    public List<Inbound> inbound(long afterSeq) {
        return List.of();
    }

    @Override
    public Reacted heart(long seq, String uid) {
        return Reacted.failed("DISABLED", true);
    }
}
