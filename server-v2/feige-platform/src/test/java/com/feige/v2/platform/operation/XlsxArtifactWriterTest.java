package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;

/**
 * {@link XlsxArtifactWriter}：产物必须是 Excel/WPS/飞书都能打开的最小 OOXML 包。
 * 不引第三方解压库——用 JDK {@link ZipInputStream} 把关键 part 抽出来断言。
 */
class XlsxArtifactWriterTest {

    @Test
    void producesOpenableOoxmlPackage() throws Exception {
        byte[] bytes = XlsxArtifactWriter.render(
                List.of("recordId", "tenantId", "state", "phone"),
                List.of(
                        List.of("id-1", "7", "ACTIVE", "138****0000"),
                        List.of("id-2", "7", "ACTIVE", "[MASKED]")));

        // OOXML 是 ZIP：前两字节必须是 PK。
        assertThat(bytes[0]).isEqualTo((byte) 'P');
        assertThat(bytes[1]).isEqualTo((byte) 'K');

        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes));
        java.util.Map<String, String> parts = new java.util.LinkedHashMap<>();
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            parts.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
        }
        // 打开工作簿必备的六件套。
        assertThat(parts).containsKeys(
                "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml",
                "xl/_rels/workbook.xml.rels", "xl/worksheets/sheet1.xml", "xl/styles.xml");

        String sheet = parts.get("xl/worksheets/sheet1.xml");
        // 表头两行数据都在；表头加粗样式 s="1"。
        assertThat(sheet).contains("<row r=\"1\">").contains("recordId").contains("phone");
        assertThat(sheet).contains("<row r=\"2\">").contains("id-1").contains("138****0000");
        assertThat(sheet).contains("<row r=\"3\">").contains("[MASKED]");
        assertThat(sheet).contains("s=\"1\"");
    }

    @Test
    void escapesXmlSpecialCharacters() throws Exception {
        byte[] bytes = XlsxArtifactWriter.render(List.of("a&b"),
                List.of(List.of("x <tag> \"quoted\" \u0001y")));
        String sheet = unzipOnly(bytes);
        assertThat(sheet).contains("a&amp;b");
        assertThat(sheet).contains("x &lt;tag&gt; &quot;quoted&quot;");
        // XML 1.0 非法控制字符（\u0001）必须被剔除，而不是写坏文件。
        assertThat(sheet).doesNotContain("\u0001");
    }

    @Test
    void columnRefLettersUpToDoubleAlphabet() {
        assertThat(XlsxArtifactWriter.columnRef(1)).isEqualTo("A");
        assertThat(XlsxArtifactWriter.columnRef(26)).isEqualTo("Z");
        assertThat(XlsxArtifactWriter.columnRef(27)).isEqualTo("AA");
        assertThat(XlsxArtifactWriter.columnRef(30)).isEqualTo("AD");
    }

    private static String unzipOnly(byte[] bytes) throws Exception {
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes));
        ZipEntry entry;
        while ((entry = zip.getNextEntry()) != null) {
            if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError("sheet1.xml missing");
    }
}
