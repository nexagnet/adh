package vn.shop.crm.imports;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * File đối soát J&amp;T (xlsx thật, đọc 18/12/2026) ghi "Ngày Gửi Hàng" và "Thời gian Ký Nhận" bằng số seri của Excel với
 * định dạng ngày tùy biến; thư viện đọc xlsx không nhận ra định dạng nên chữ nhận được là "46216.58068287037" và ngày
 * trước đây bị bỏ trống: đơn không bao giờ được coi là đã ký nhận.
 */
class ExcelSerialDateTest {

    @Test
    void docSoSeriExcelThanhNgayGio() {
        assertThat(ImportService.parseDate("46216.58068287037")).isEqualTo(LocalDateTime.of(2026, 7, 13, 13, 56, 11));
        assertThat(ImportService.parseDate("46215.72866898148")).isEqualTo(LocalDateTime.of(2026, 7, 12, 17, 29, 17));
        assertThat(ImportService.parseDate("46216")).isEqualTo(LocalDateTime.of(2026, 7, 13, 0, 0));
    }

    @Test
    void khongDocNhamSoKhacThanhNgay() {
        assertThat(ImportService.parseDate("250000")).isNull();          // tiền
        assertThat(ImportService.parseDate("842608618680")).isNull();    // mã vận đơn
        assertThat(ImportService.parseDate("19999")).isNull();           // trước 1954
        assertThat(ImportService.parseDate("80000")).isNull();           // sau 2119
        assertThat(ImportService.parseDate("1234")).isNull();
    }

    @Test
    void cacDinhDangNgayCuVanDocDuoc() {
        assertThat(ImportService.parseDate("13/07/2026 13:56:11")).isEqualTo(LocalDateTime.of(2026, 7, 13, 13, 56, 11));
        assertThat(ImportService.parseDate("2026-07-13")).isEqualTo(LocalDateTime.of(2026, 7, 13, 0, 0));
        assertThat(ImportService.parseDate("")).isNull();
    }

    /** Dựng xlsx đúng kiểu J&T (ô ngày là số, định dạng "yyyy-MM-dd HH:mm:ss", applyNumberFormat="true") rồi đọc cả chuỗi. */
    @Test
    void xlsxKieuJtDocRaNgay() throws IOException {
        List<List<String>> rows = TabularReader.read(jtLikeXlsx(), 100_000_000L);
        String cell = rows.get(1).get(1);
        assertThat(ImportService.parseDate(cell)).isEqualTo(LocalDateTime.of(2026, 7, 13, 13, 56, 11));
    }

    private static byte[] jtLikeXlsx() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "[Content_Types].xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                    <Default Extension="xml" ContentType="application/xml"/>
                    <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                    <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                    <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                    </Types>""");
            put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                    </Relationships>""");
            put(zip, "xl/workbook.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                    <sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>""");
            put(zip, "xl/_rels/workbook.xml.rels", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                    <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                    </Relationships>""");
            put(zip, "xl/styles.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <numFmts count="2"><numFmt numFmtId="41" formatCode="_ * #,##0_ ;_ * \\-#,##0_ ;_ * &quot;-&quot;_ ;_ @_ "/><numFmt numFmtId="164" formatCode="yyyy-MM-dd HH:mm:ss"/></numFmts>
                    <fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>
                    <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
                    <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                    <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                    <cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                    <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="true" applyFont="true"/></cellXfs>
                    </styleSheet>""");
            put(zip, "xl/worksheets/sheet1.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                    <sheetData>
                    <row r="1"><c r="A1" t="inlineStr"><is><t>Mã vận đơn</t></is></c><c r="B1" t="inlineStr"><is><t>Thời gian Ký Nhận</t></is></c></row>
                    <row r="2"><c r="A2" t="inlineStr"><is><t>861000000001</t></is></c><c r="B2" s="1"><v>46216.58068287037</v></c></row>
                    </sheetData>
                    </worksheet>""");
        }
        return out.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
