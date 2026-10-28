package com.feige.v2.platform.operation;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 最小 OOXML（.xlsx）写出器：零新增依赖，只用 JDK {@link java.util.zip} + XML 文本。
 *
 * <p>导出产物是扁平行集（表头 + N 行字符串），不需要公式/图表/多 sheet——手写 OOXML
 * 比引入 Apache POI（传递依赖 commons-compress/xmlbeans，还要过 dependency-check）更贴合本仓
 * "最小依赖、fail-closed" 的纪律。产物用 inline string（{@code t="inlineStr"}），跳过
 * sharedStrings 表；表头行加粗（{@code xl/styles.xml} 的第二个 cellXf）。Excel / WPS /
 * LibreOffice / 飞书表格导入均可打开。
 *
 * <p>XML 转义与非法控制字符剔除在 {@link #esc(Object)} 完成：数据来自读模型投影（脱敏占位、
 * 金额分、ISO 时刻），正常不含控制字符，但 fail-closed 地剔除而不是让 Excel 打不开文件。
 */
public final class XlsxArtifactWriter {

    private XlsxArtifactWriter() {
    }

    /**
     * 渲染单 sheet 工作簿。
     *
     * @param header 表头列（与每行 values 等长）
     * @param rows   数据行；每行与 header 等长
     */
    public static byte[] render(List<String> header, List<List<String>> rows) {
        int cols = header.size();
        StringBuilder sheet = new StringBuilder(1 << 16);
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
                .append("<cols>");
        // 首列（recordId）窄一点，其余列宽统一 22（约 11 个汉字）。
        sheet.append("<col min=\"1\" max=\"1\" width=\"26\" customWidth=\"1\"/>");
        if (cols > 1) {
            sheet.append("<col min=\"2\" max=\"").append(cols).append("\" width=\"22\" customWidth=\"1\"/>");
        }
        sheet.append("</cols><sheetData>");
        appendRow(sheet, 1, header, true);
        int r = 2;
        for (List<String> row : rows) {
            appendRow(sheet, r++, row, false);
        }
        sheet.append("</sheetData></worksheet>");

        ByteArrayOutputStream buffer = new ByteArrayOutputStream(1 << 20);
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            put(zip, "[Content_Types].xml", CONTENT_TYPES);
            put(zip, "_rels/.rels", ROOT_RELS);
            put(zip, "xl/workbook.xml", WORKBOOK);
            put(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS);
            put(zip, "xl/styles.xml", STYLES);
            put(zip, "xl/worksheets/sheet1.xml", sheet.toString());
        } catch (IOException ex) {
            throw ErrorCode.INTERNAL_ERROR.of("导出 XLSX 写出失败", ex);
        }
        return buffer.toByteArray();
    }

    private static void appendRow(StringBuilder out, int rowIndex, List<String> values, boolean header) {
        out.append("<row r=\"").append(rowIndex).append("\">");
        for (int c = 0; c < values.size(); c++) {
            String ref = columnRef(c + 1) + rowIndex;
            out.append("<c r=\"").append(ref).append("\" t=\"inlineStr\"")
                    .append(header ? " s=\"1\"" : "")
                    .append("><is><t xml:space=\"preserve\">").append(esc(values.get(c)))
                    .append("</t></is></c>");
        }
        out.append("</row>");
    }

    /** 1→A, 2→B … 26→Z, 27→AA（导出列上限 40，双字母足够）。 */
    static String columnRef(int oneBased) {
        StringBuilder sb = new StringBuilder(2);
        int n = oneBased;
        while (n > 0) {
            n--;
            sb.insert(0, (char) ('A' + (n % 26)));
            n /= 26;
        }
        return sb.toString();
    }

    /** XML 转义 + 剔除 XML 1.0 非法控制字符（保留 tab/newline，它们在 XML 里合法）。 */
    private static String esc(Object value) {
        if (value == null) {
            return "";
        }
        String raw = value.toString();
        StringBuilder out = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch < 0x20 && ch != 0x09 && ch != 0x0A && ch != 0x0D) {
                continue; // 非法控制字符直接丢弃
            }
            switch (ch) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> out.append(ch);
            }
        }
        return out.toString();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static final String CONTENT_TYPES = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
              <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
            </Types>
            """;

    private static final String ROOT_RELS = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
            </Relationships>
            """;

    private static final String WORKBOOK = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                      xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets><sheet name="导出数据" sheetId="1" r:id="rId1"/></sheets>
            </workbook>
            """;

    private static final String WORKBOOK_RELS = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
              <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
            </Relationships>
            """;

    private static final String STYLES = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <fonts count="2">
                <font><sz val="11"/><name val="Calibri"/></font>
                <font><b/><sz val="11"/><name val="Calibri"/></font>
              </fonts>
              <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
              <borders count="1"><border/></borders>
              <cellStyleXfs count="1"><xf/></cellStyleXfs>
              <cellXfs count="2"><xf/><xf fontId="1" applyFont="1"/></cellXfs>
            </styleSheet>
            """;
}
