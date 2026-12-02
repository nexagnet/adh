package vn.shop.crm.zalo;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Khóa chỗ gọi lệnh GHI lên Zalo (ADR-0003 mục 6): việc tự động chỉ ghi từ làn gửi (nhịp của {@link ZaloAutoScheduler}). Hai ngoại lệ do người
 * bấm trên web: "Thử lại phó nhóm" ({@code ZaloGroupCreationService}) và tự tham gia nhóm ({@code ZaloSharedGroupJoin}). Thêm một chỗ gọi mới
 * thì test này đỏ, và người thêm phải chỉ ra nó chạy ở làn gửi.
 */
class ZaloWriteCallSitesTest {

    private static final Pattern WRITE = Pattern.compile("\\.(addToGroup|addSharedGroupMember|sendByPhone|sendByUid|sendReply|sendFriendRequest"
            + "|acceptFriendRequest|undoFriendRequest|createGroup|setDeputy|reconcileDeputy|reconcileDeputyUnknownRole|joinGroupViaLink|heart)\\(");

    private static final Path ROOT = Path.of("src/main/java/vn/shop/crm");

    @Test
    void lenhGhiZaloChiNamOCacLopCuaLanGui() throws IOException {
        List<String> files = new ArrayList<>();
        try (Stream<Path> all = Files.walk(Path.of("src/main/java"))) {
            for (Path f : all.filter(x -> x.toString().endsWith(".java")).toList()) {
                if (WRITE.matcher(Files.readString(f)).find()) {
                    files.add(f.getFileName().toString());
                }
            }
        }
        assertThat(files).containsExactlyInAnyOrder(
                // lớp bọc và cổng gửi chung
                "SafeZaloLink.java", "ZaloMessageService.java",
                // làn gửi: nhịp của bộ hẹn giờ gửi
                "ZaloAutoService.java", "ZaloDeputyReconcileService.java", "ZaloFollowupSender.java", "ZaloFriendAcceptSender.java",
                "ZaloFriendAskSender.java", "ZaloFriendRequestSender.java", "ZaloFriendUndoSender.java", "ZaloInviteSender.java",
                "ZaloReactionSender.java", "ZaloReplySender.java", "ZaloWelcomeSender.java",
                // làn gửi, kèm ngoại lệ người bấm trên web
                "ZaloGroupCreationService.java", "ZaloSharedGroupJoin.java");
    }

    @Test
    void lanDocVaLanHieuKhongCamNguoiGuiNao() throws IOException {
        List<Path> files = new ArrayList<>();
        files.add(ROOT.resolve("zalo/ZaloInboxLanes.java"));
        files.add(ROOT.resolve("zalo/ZaloInboxService.java"));
        files.add(ROOT.resolve("zalo/ZaloInboundStore.java"));
        try (Stream<Path> inbox = Files.walk(ROOT.resolve("inbox"))) {
            files.addAll(inbox.filter(x -> x.toString().endsWith(".java")).toList());
        }
        Pattern holds = Pattern.compile("\\b(Zalo[A-Za-z]*Sender|ZaloReactor|ZaloMessageService|ZaloMessenger|ZaloAutoService)\\s+[a-z]\\w*\\s*[;,)=]");
        for (Path f : files) {
            String code = Files.readString(f);
            assertThat(WRITE.matcher(code).find()).as(f.toString()).isFalse();
            assertThat(holds.matcher(code).find()).as(f.toString()).isFalse();
        }
    }
}
