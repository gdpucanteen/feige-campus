package com.feige.v2.platform.media;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link ImageMetadataStripper}：PNG/WebP 隐私元数据剥离（V90 从 JPEG 扩展到
 * PNG eXIf/XMP 与 WebP EXIF/XMP），像素/图像 chunk 原样保留，畸形输入失败安全。
 */
@DisplayName("图片元数据剥离：PNG/WebP 扩展")
class ImageMetadataStripperTest {

    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    /** 带 eXIf(GPS) 与 XMP iTXt 的最小 PNG：IHDR + eXIf + iTXt + IDAT + IEND。 */
    private static byte[] pngWithMetadata() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PNG_SIGNATURE);
        out.writeBytes(pngChunk("IHDR", ihdr()));
        out.writeBytes(pngChunk("eXIf", "Exif\u0000\u0000FAKE-GPS-22.5".getBytes(StandardCharsets.ISO_8859_1)));
        out.writeBytes(pngChunk("iTXt", xmpText().getBytes(StandardCharsets.ISO_8859_1)));
        out.writeBytes(pngChunk("IDAT", "PIXEL-DATA-KEEP".getBytes(StandardCharsets.ISO_8859_1)));
        out.writeBytes(pngChunk("IEND", new byte[0]));
        return out.toByteArray();
    }

    private static byte[] ihdr() {
        byte[] ihdr = new byte[13];
        ihdr[0] = 0;
        ihdr[1] = 0;
        ihdr[2] = 0;
        ihdr[3] = 16; // width 16
        ihdr[4] = 0;
        ihdr[5] = 0;
        ihdr[6] = 0;
        ihdr[7] = 16; // height 16
        ihdr[8] = 8;  // bit depth
        ihdr[9] = 6;  // color type RGBA
        return ihdr;
    }

    private static String xmpText() {
        return "XML:com.adobe.xmp\u0000\u0000\u0000\u0000<x:xmpmeta>GPS</x:xmpmeta>";
    }

    private static byte[] pngChunk(String type, byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeBe32(out, data.length);
        out.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(data);
        out.writeBytes(new byte[4]); // CRC：剥离器不做 CRC 校验，夹具只需结构完整
        return out.toByteArray();
    }

    private static byte[] webpWithMetadata() {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] vp8x = new byte[10];
        vp8x[0] = (byte) 0x0C; // EXIF|XMP 标志位都置上：剥离后必须清掉
        body.writeBytes(webpChunk("VP8X", vp8x));
        body.writeBytes(webpChunk("EXIF", "FAKE-GPS-33.1".getBytes(StandardCharsets.ISO_8859_1)));
        body.writeBytes(webpChunk("XMP ", "<x:xmpmeta/>".getBytes(StandardCharsets.ISO_8859_1)));
        body.writeBytes(webpChunk("VP8L", "LOSSLESS-PIXELS-KEEP".getBytes(StandardCharsets.ISO_8859_1)));
        return riff(body.toByteArray());
    }

    private static byte[] riff(byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("RIFF".getBytes(StandardCharsets.US_ASCII));
        writeLe32(out, body.length + 4);
        out.writeBytes("WEBP".getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(body);
        return out.toByteArray();
    }

    private static byte[] webpChunk(String fourCc, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(fourCc.getBytes(StandardCharsets.US_ASCII));
        writeLe32(out, payload.length);
        out.writeBytes(payload);
        if (payload.length % 2 == 1) {
            out.write(0);
        }
        return out.toByteArray();
    }

    private static void writeBe32(ByteArrayOutputStream out, int value) {
        out.write((value >>> 24) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeLe32(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 24) & 0xFF);
    }

    @Test
    @DisplayName("PNG：eXIf 与 XMP 文本块被删，IHDR/IDAT/IEND 与像素数据保留")
    void stripsPngMetadata() {
        byte[] original = pngWithMetadata();
        var cleaned = ImageMetadataStripper.strip(MediaType.IMAGE_PNG, original);

        assertThat(cleaned).isPresent();
        byte[] result = cleaned.get();
        assertThat(result.length).isLessThan(original.length);
        String asLatin = new String(result, StandardCharsets.ISO_8859_1);
        assertThat(asLatin).doesNotContain("eXIf").doesNotContain("FAKE-GPS").doesNotContain("xmpmeta");
        assertThat(asLatin).contains("IHDR").contains("IDAT").contains("PIXEL-DATA-KEEP").contains("IEND");
        assertThat(Arrays.copyOfRange(result, 0, 8)).isEqualTo(PNG_SIGNATURE);
    }

    @Test
    @DisplayName("PNG：无隐私块时返回 empty（调用方沿用原字节，不做无意义改写）")
    void keepsPngWithoutMetadata() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(PNG_SIGNATURE);
        out.writeBytes(pngChunk("IHDR", ihdr()));
        out.writeBytes(pngChunk("IDAT", "PIXELS".getBytes(StandardCharsets.ISO_8859_1)));
        out.writeBytes(pngChunk("IEND", new byte[0]));
        assertThat(ImageMetadataStripper.strip(MediaType.IMAGE_PNG, out.toByteArray())).isEmpty();
    }

    @Test
    @DisplayName("WebP：EXIF/XMP chunk 被删、VP8X 标志位清掉、RIFF 长度重算，图像 chunk 保留")
    void stripsWebpMetadata() {
        byte[] original = webpWithMetadata();
        var cleaned = ImageMetadataStripper.strip(MediaType.IMAGE_WEBP, original);

        assertThat(cleaned).isPresent();
        byte[] result = cleaned.get();
        assertThat(result.length).isLessThan(original.length);
        String asLatin = new String(result, StandardCharsets.ISO_8859_1);
        assertThat(asLatin).startsWith("RIFF").contains("WEBP");
        assertThat(asLatin).doesNotContain("EXIF").doesNotContain("FAKE-GPS").doesNotContain("xmpmeta");
        assertThat(asLatin).contains("VP8X").contains("VP8L").contains("LOSSLESS-PIXELS-KEEP");
        // RIFF size = 文件总长 - 8；VP8X flags 的 EXIF(0x08)/XMP(0x04) 必须清零。
        int riffSize = (result[4] & 0xFF) | ((result[5] & 0xFF) << 8)
                | ((result[6] & 0xFF) << 16) | ((result[7] & 0xFF) << 24);
        assertThat(riffSize).isEqualTo(result.length - 8);
        assertThat(result[20] & 0x0C).isZero();
    }

    @Test
    @DisplayName("畸形/截断输入失败安全：返回 empty，绝不产出可能写坏的字节")
    void malformedInputIsEmpty() {
        assertThat(ImageMetadataStripper.strip(MediaType.IMAGE_PNG, new byte[] {1, 2, 3})).isEmpty();
        assertThat(ImageMetadataStripper.strip(MediaType.IMAGE_WEBP, new byte[] {'R', 'I', 'F', 'F'})).isEmpty();
        byte[] truncated = Arrays.copyOf(pngWithMetadata(), pngWithMetadata().length - 20);
        assertThat(ImageMetadataStripper.strip(MediaType.IMAGE_PNG, truncated)).isEmpty();
        assertThat(ImageMetadataStripper.strip(MediaType.IMAGE_GIF, pngWithMetadata())).isEmpty();
        assertThat(ImageMetadataStripper.strip(null, pngWithMetadata())).isEmpty();
    }
}
