package com.feige.v2.platform.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link JpegMetadataStripper}：无损摘除 EXIF/IPTC/XMP/注释段，图像比特流原样保留。
 */
class JpegMetadataStripperTest {

    /** 构造一个最小合法 marker 链 JPEG：SOI + APP0(JFIF) + 可选 EXIF + SOF0 + SOS + 熵数据 + EOI。 */
    private static byte[] jpeg(boolean withExif) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, 0xFF, 0xD8);                                  // SOI
        write(out, 0xFF, 0xE0, 0x00, 0x10);                      // APP0 段长 16
        out.writeBytes("JFIF".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(new byte[10]);
        if (withExif) {
            // APP1 EXIF：段长 30（含自身 2 字节），payload 里塞一段"GPS"标记字节供断言
            byte[] exifPayload = "Exif\0\0FAKE-GPS-LAT-LON-MODEL".getBytes(StandardCharsets.US_ASCII);
            int segLen = exifPayload.length + 2;
            write(out, 0xFF, 0xE1, (byte) (segLen >> 8), (byte) segLen);
            out.writeBytes(exifPayload);
        }
        write(out, 0xFF, 0xC0, 0x00, 0x08);                      // SOF0 段长 8
        out.write(8);
        write(out, 0x00, 0x10);                                  // 高 16
        write(out, 0x00, 0x10);                                  // 宽 16
        out.write(3);                                            // 分量数
        write(out, 0xFF, 0xDA, 0x00, 0x02);                      // SOS 段长 2（无分量规格）
        out.writeBytes("ENTROPY-DATA-HERE".getBytes(StandardCharsets.US_ASCII));
        write(out, 0xFF, 0xD9);                                  // EOI
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, int... bytes) {
        for (int b : bytes) {
            out.write(b);
        }
    }

    @Test
    @DisplayName("含 EXIF：摘掉 APP1，保留 JFIF/SOF/SOS 熵数据，结果更短")
    void stripsExifSegment() {
        byte[] original = jpeg(true);
        Optional<byte[]> cleanedOpt = JpegMetadataStripper.strip(original);

        assertThat(cleanedOpt).isPresent();
        byte[] cleaned = cleanedOpt.get();
        assertThat(cleaned).hasSizeLessThan(original.length);
        // 仍以 SOI 开头
        assertThat(cleaned[0] & 0xFF).isEqualTo(0xFF);
        assertThat(cleaned[1] & 0xFF).isEqualTo(0xD8);
        // JFIF 保留、SOF0 保留、熵数据保留、EOI 保留
        String text = new String(cleaned, StandardCharsets.ISO_8859_1);
        assertThat(text).contains("JFIF").contains("ENTROPY-DATA-HERE");
        assertThat((cleaned[cleaned.length - 2] & 0xFF)).isEqualTo(0xFF);
        assertThat((cleaned[cleaned.length - 1] & 0xFF)).isEqualTo(0xD9);
        // EXIF 标记串已不存在
        assertThat(text).doesNotContain("FAKE-GPS").doesNotContain("Exif");
    }

    @Test
    @DisplayName("无 EXIF：没有可摘段，返回 empty，调用方沿用原字节")
    void passthroughWhenNoMetadata() {
        byte[] original = jpeg(false);
        assertThat(JpegMetadataStripper.strip(original)).isEmpty();
    }

    @Test
    @DisplayName("畸形/截断段：返回 empty，绝不把图写坏")
    void malformedReturnsEmpty() {
        // APP1 段声明长度远超实际字节 → 越界
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, 0xFF, 0xD8, 0xFF, 0xE1, 0x01, 0x00); // APP1 段长 256，但后面没字节
        assertThat(JpegMetadataStripper.strip(out.toByteArray())).isEmpty();
    }

    @Test
    @DisplayName("非 JPEG 头：返回 empty")
    void nonJpegReturnsEmpty() {
        assertThat(JpegMetadataStripper.strip(new byte[] {1, 2, 3, 4})).isEmpty();
        assertThat(JpegMetadataStripper.strip(null)).isEmpty();
    }
}
