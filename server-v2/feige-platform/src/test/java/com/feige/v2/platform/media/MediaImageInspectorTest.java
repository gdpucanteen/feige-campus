package com.feige.v2.platform.media;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 图片头部体检器：五种格式必须从**各自正确的偏移**解出宽高（宽高互换/偏移错位都能被
 * 精确断言抓住），炸弹/截断必须拒绝。
 *
 * <p>夹具全部按公开规范手工拼装，不引编解码库——测的是头部解析这件事本身。
 */
class MediaImageInspectorTest {

    private static final long MAX_PIXELS = 100_000_000L;
    private static final int MAX_DIMENSION = 20_000;

    // ------------------------------------------------------------------ 宽高解析

    @Test
    @DisplayName("PNG：IHDR 大端宽高")
    void parsesPng() {
        assertThat(require(MediaType.IMAGE_PNG, png(1920, 1080)))
                .isEqualTo(new MediaImageInspector.Dimensions(1920, 1080));
    }

    @Test
    @DisplayName("JPEG：走 marker 链跳过 APP0/APP1 找到 SOF（含渐进式 SOF2）")
    void parsesJpegAcrossMarkers() {
        assertThat(require(MediaType.IMAGE_JPEG, jpegWithAppSegments(3024, 4032)))
                .isEqualTo(new MediaImageInspector.Dimensions(3024, 4032));
    }

    @Test
    @DisplayName("GIF：逻辑屏幕小端宽高")
    void parsesGif() {
        assertThat(require(MediaType.IMAGE_GIF, gif(640, 480)))
                .isEqualTo(new MediaImageInspector.Dimensions(640, 480));
    }

    @Test
    @DisplayName("BMP：DIB 头小端宽高；负高度（自顶向下）取绝对值")
    void parsesBmpIncludingNegativeHeight() {
        assertThat(require(MediaType.IMAGE_BMP, bmp(800, 600)))
                .isEqualTo(new MediaImageInspector.Dimensions(800, 600));
        assertThat(require(MediaType.IMAGE_BMP, bmp(800, -600)))
                .isEqualTo(new MediaImageInspector.Dimensions(800, 600));
    }

    @Test
    @DisplayName("WebP：VP8X / VP8 / VP8L 三种容器都解得出宽高")
    void parsesWebpAllContainers() {
        assertThat(require(MediaType.IMAGE_WEBP, webpVp8x(1024, 768)))
                .isEqualTo(new MediaImageInspector.Dimensions(1024, 768));
        assertThat(require(MediaType.IMAGE_WEBP, webpVp8(1024, 768)))
                .isEqualTo(new MediaImageInspector.Dimensions(1024, 768));
        assertThat(require(MediaType.IMAGE_WEBP, webpVp8l(1024, 768)))
                .isEqualTo(new MediaImageInspector.Dimensions(1024, 768));
    }

    // ------------------------------------------------------------------ 拒绝路径

    @Test
    @DisplayName("总像素超限拒绝（炸弹主体）：几十字节也不能声明 65535×65535")
    void rejectsTotalPixelBomb() {
        assertThatThrownBy(() -> require(MediaType.IMAGE_PNG, png(65535, 65535)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
    }

    @Test
    @DisplayName("单边超限拒绝：1×200000 总像素不大，但单边压垮解码器")
    void rejectsExtremeSingleDimension() {
        assertThatThrownBy(() -> require(MediaType.IMAGE_PNG, png(1, 200_000)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
    }

    @Test
    @DisplayName("截断头部拒绝：拿不到可信宽高就不放行")
    void rejectsTruncatedHeaders() {
        assertThatThrownBy(() -> require(MediaType.IMAGE_PNG, truncate(png(16, 16), 8)))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
        assertThatThrownBy(() -> require(MediaType.IMAGE_JPEG, truncate(jpegWithAppSegments(16, 16), 6)))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> require(MediaType.IMAGE_GIF, truncate(gif(16, 16), 6)))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("JPEG 没有 SOF（畸形）：拒绝而不是放行")
    void rejectsJpegWithoutStartOfFrame() {
        byte[] noSof = new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
        assertThatThrownBy(() -> require(MediaType.IMAGE_JPEG, noSof))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.MEDIA_REJECTED);
    }

    @Test
    @DisplayName("非图片类型直接放行：视频/文档/音频不在这条防线内")
    void nonImagesPassThrough() {
        assertThat(MediaImageInspector.requireWithinLimits(
                MediaType.VIDEO_MP4, new byte[64], MAX_PIXELS, MAX_DIMENSION)).isNull();
        assertThat(MediaImageInspector.requireWithinLimits(
                null, new byte[64], MAX_PIXELS, MAX_DIMENSION)).isNull();
        assertThatCode(() -> MediaImageInspector.requireWithinLimits(
                MediaType.DOCUMENT_PDF, new byte[64], MAX_PIXELS, MAX_DIMENSION)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("策略边界恰好通过：10000×10000=1 亿像素不误伤")
    void boundaryExactlyAtLimitPasses() {
        assertThat(require(MediaType.IMAGE_PNG, png(10_000, 10_000)))
                .isEqualTo(new MediaImageInspector.Dimensions(10_000, 10_000));
        assertThat(require(MediaType.IMAGE_PNG, png(20_000, 1)))
                .isEqualTo(new MediaImageInspector.Dimensions(20_000, 1));
    }

    // ------------------------------------------------------------------ 夹具

    private static MediaImageInspector.Dimensions require(MediaType type, byte[] payload) {
        return MediaImageInspector.requireWithinLimits(type, payload, MAX_PIXELS, MAX_DIMENSION);
    }

    /** 最小 PNG：签名 + IHDR(13 字节 payload)。 */
    private static byte[] png(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, 8);
        out.write(new byte[] {0x00, 0x00, 0x00, 0x0D}, 0, 4);
        out.write("IHDR".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(be32(width), 0, 4);
        out.write(be32(height), 0, 4);
        out.write(new byte[] {8, 6, 0, 0, 0}, 0, 5);
        return out.toByteArray();
    }

    /** JPEG：SOI + APP0(JFIF，段长16) + APP1(EXIF 状段，验证跨段跳过) + SOF2(渐进式) + EOI。 */
    private static byte[] jpegWithAppSegments(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD8}, 0, 2);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE0, 0x00, 0x10}, 0, 4);
        out.write("JFIF".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(new byte[10], 0, 10);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xE1, 0x00, 0x08}, 0, 4);
        out.write("EXIFabcd".getBytes(StandardCharsets.US_ASCII), 0, 8);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xC2, 0x00, 0x08}, 0, 4); // SOF2
        out.write(8);
        out.write(be16(height), 0, 2);
        out.write(be16(width), 0, 2);
        out.write(0);
        out.write(new byte[] {(byte) 0xFF, (byte) 0xD9}, 0, 2);
        return out.toByteArray();
    }

    /** 最小 GIF：签名 + 逻辑屏幕宽高。 */
    private static byte[] gif(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("GIF89a".getBytes(StandardCharsets.US_ASCII), 0, 6);
        out.write(le16(width), 0, 2);
        out.write(le16(height), 0, 2);
        return out.toByteArray();
    }

    /** 最小 BMP：文件头(14) + DIB 头前 8 字节（宽 18/高 22 偏移）+ 尾部补齐。 */
    private static byte[] bmp(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[14], 0, 14);
        out.write(le32(40), 0, 4); // DIB 头 size（BITMAPINFOHEADER）：宽必须在 18、高在 22
        out.write(le32(width), 0, 4);
        out.write(le32(height), 0, 4);
        out.write(new byte[16], 0, 16);
        return out.toByteArray();
    }

    /** WebP VP8X：RIFF + 'WEBP' + 'VP8X' + chunk size(4) + flags(4) + 画布宽高各 3 字节小端（存 -1）。 */
    private static byte[] webpVp8x(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("RIFF".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(le32(30), 0, 4);
        out.write("WEBP".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write("VP8X".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(le32(10), 0, 4); // chunk size = flags(4) + w(3) + h(3)
        out.write(new byte[] {0x10, 0, 0, 0}, 0, 4);
        out.write(le24(width - 1), 0, 3);
        out.write(le24(height - 1), 0, 3);
        return out.toByteArray();
    }

    /** WebP VP8（有损）：chunk 头 8 字节 + 帧Tag(3) + 同步码(3) + 宽高各 2 字节小端 14 位。 */
    private static byte[] webpVp8(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("RIFF".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(le32(30), 0, 4);
        out.write("WEBP".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write("VP8 ".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(le32(20), 0, 4);
        out.write(new byte[3], 0, 3);
        out.write(new byte[] {(byte) 0x9D, 0x01, 0x2A}, 0, 3);
        out.write(le16((width - 1) & 0x3FFF), 0, 2);
        out.write(le16((height - 1) & 0x3FFF), 0, 2);
        return out.toByteArray();
    }

    /** WebP VP8L（无损）：chunk 头 8 字节 + 签名 0x2F + 32 位小端打包（低14位宽-1、次14位高-1）。 */
    private static byte[] webpVp8l(int width, int height) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("RIFF".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(le32(30), 0, 4);
        out.write("WEBP".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write("VP8L".getBytes(StandardCharsets.US_ASCII), 0, 4);
        out.write(le32(5), 0, 4);
        out.write(0x2F);
        int bits = ((width - 1) & 0x3FFF) | (((height - 1) & 0x3FFF) << 14);
        out.write(le32(bits), 0, 4);
        return out.toByteArray();
    }

    private static byte[] truncate(byte[] payload, int length) {
        byte[] cut = new byte[Math.min(length, payload.length)];
        System.arraycopy(payload, 0, cut, 0, cut.length);
        return cut;
    }

    private static byte[] be16(int value) {
        return new byte[] {(byte) (value >>> 8), (byte) value};
    }

    private static byte[] be32(int value) {
        return new byte[] {(byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value};
    }

    private static byte[] le16(int value) {
        return new byte[] {(byte) value, (byte) (value >>> 8)};
    }

    private static byte[] le24(int value) {
        return new byte[] {(byte) value, (byte) (value >>> 8), (byte) (value >>> 16)};
    }

    private static byte[] le32(int value) {
        return new byte[] {(byte) value, (byte) (value >>> 8), (byte) (value >>> 16), (byte) (value >>> 24)};
    }
}
