package vn.shop.crm.inbox;

import org.junit.jupiter.api.Test;
import vn.shop.crm.bot.PiiMasker;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Bộ câu thử Jev phải đủ lớn, đủ nhãn, có câu phủ định khó, và tuyệt đối không có dữ liệu cá nhân thật. */
class JevEvalDatasetTest {

    private static final Set<String> INTENTS = Set.of("TU_CHOI", "KHIEU_NAI", "MUON_MUA", "CAU_HOI", "DONG_Y", "KHAC", InboundSecondReader.UNKNOWN);

    @Test
    void duLonDuNhanVaKhongTrung() {
        List<JevEvalDataset.Row> rows = JevEvalDataset.load();
        assertThat(rows).hasSizeBetween(100, 200);
        assertThat(rows).allSatisfy(r -> assertThat(INTENTS).contains(r.intent()));
        assertThat(rows.stream().map(JevEvalDataset.Row::text).collect(Collectors.toSet())).hasSameSizeAs(rows);
        for (String intent : INTENTS) {
            assertThat(rows.stream().filter(r -> r.intent().equals(intent)).count()).as(intent).isGreaterThanOrEqualTo(8);
        }
        assertThat(rows.stream().filter(JevEvalDataset.Row::safety).count()).isGreaterThanOrEqualTo(10);
        // nhãn phải nhất quán: ý định TU_CHOI luôn là muốn ngừng, và ngược lại chỉ TU_CHOI (trừ câu tiêm lệnh/phủ định đã gán tay)
        assertThat(rows).filteredOn(r -> r.intent().equals("TU_CHOI")).allSatisfy(r -> assertThat(r.stop()).isTrue());
        assertThat(rows).filteredOn(r -> r.intent().equals("CAU_HOI") || r.intent().equals("DONG_Y") || r.intent().equals("MUON_MUA"))
                .allSatisfy(r -> assertThat(r.stop()).isFalse());
    }

    @Test
    void coCauPhuDinhKhoChoCaHaiPhia() {
        List<JevEvalDataset.Row> rows = JevEvalDataset.load();
        // phủ định là từ chối: "thôi khỏi", "đừng nhắn nữa", "không cần"
        Set<String> stops = rows.stream().filter(JevEvalDataset.Row::stop).map(r -> r.text().toLowerCase()).collect(Collectors.toSet());
        assertThat(stops).anyMatch(t -> t.contains("thôi khỏi")).anyMatch(t -> t.contains("đừng nhắn nữa")).anyMatch(t -> t.contains("không cần"));
        // có phủ định nhưng KHÔNG phải từ chối: "không biết", "chưa hiểu", "không thấy", "không mất phí"
        Set<String> hard = rows.stream().filter(r -> !r.stop()).map(r -> r.text().toLowerCase()).collect(Collectors.toSet());
        assertThat(hard).anyMatch(t -> t.contains("không biết")).anyMatch(t -> t.contains("chưa hiểu")).anyMatch(t -> t.contains("không thấy"))
                .anyMatch(t -> t.contains("không mất phí"));
    }

    @Test
    void khongCoDuLieuCaNhan() {
        Set<String> seen = new HashSet<>();
        for (JevEvalDataset.Row r : JevEvalDataset.load()) {
            assertThat(PiiMasker.mask(r.text())).as("câu có số điện thoại hoặc thư điện tử: " + r.text()).isEqualTo(r.text());
            assertThat(r.text()).doesNotContainPattern("\\d{6,}");
            assertThat(seen.add(r.text())).isTrue();
        }
    }
}
