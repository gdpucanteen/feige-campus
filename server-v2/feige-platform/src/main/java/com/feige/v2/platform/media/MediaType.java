package com.feige.v2.platform.media;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 服务端可受理的媒体类型白名单：每种类型登记魔数、可声明扩展名别名与体积上限。
 *
 * <p>扩展名与 {@code Content-Type} 只是**声明**，类型判定一律以 {@link MediaTypeSniffer} 的魔数结果为准；
 * 声明与魔数不一致时按伪装处理（{@code MEDIA_REJECTED}）。
 *
 * <p>{@code magicHex} 中小写 {@code ?} 表示任意半字节，因此 RIFF 容器里 4 字节的长度字段写成
 * {@code ????????}；MP4 的前 4 字节是可变的 box 长度，{@code ftyp} 落在第 4~7 字节，
 * 于是写成 {@code ????????66747970}。
 */
public enum MediaType {

    IMAGE_JPEG("image/jpeg", "jpg", List.of("ffd8ff"), List.of("jpg", "jpeg", "jpe"), 10L * 1024 * 1024),
    IMAGE_PNG("image/png", "png", List.of("89504e470d0a1a0a"), List.of("png"), 10L * 1024 * 1024),
    IMAGE_GIF("image/gif", "gif", List.of("474946383761", "474946383961"), List.of("gif"), 8L * 1024 * 1024),
    IMAGE_WEBP("image/webp", "webp", List.of("52494646????????57454250"), List.of("webp"), 10L * 1024 * 1024),
    IMAGE_BMP("image/bmp", "bmp", List.of("424d"), List.of("bmp", "dib"), 10L * 1024 * 1024),
    VIDEO_MP4("video/mp4", "mp4", List.of("????????66747970"), List.of("mp4", "m4v"), 200L * 1024 * 1024),
    AUDIO_MP3("audio/mpeg", "mp3", List.of("494433"), List.of("mp3"), 30L * 1024 * 1024),
    AUDIO_WAV("audio/wav", "wav", List.of("52494646????????57415645"), List.of("wav", "wave"), 30L * 1024 * 1024),
    DOCUMENT_PDF("application/pdf", "pdf", List.of("255044462d"), List.of("pdf"), 20L * 1024 * 1024);

    private final String mime;
    private final String canonicalExtension;
    private final List<String> magicHex;
    private final List<String> acceptedExtensions;
    private final long maxBytes;

    MediaType(String mime, String canonicalExtension, List<String> magicHex, List<String> acceptedExtensions,
              long maxBytes) {
        this.mime = mime;
        this.canonicalExtension = canonicalExtension;
        // 文件类型白名单是全局共享的枚举常量：这两个清单一旦被人拿到引用改一笔，
        // 全站的内容类型校验就跟着变了，所以在这里钉成不可变。
        this.magicHex = List.copyOf(magicHex);
        this.acceptedExtensions = List.copyOf(acceptedExtensions);
        this.maxBytes = maxBytes;
    }

    public String mime() {
        return mime;
    }

    /** 落库与 key 生成使用的规范扩展名（别名统一到它）。 */
    public String canonicalExtension() {
        return canonicalExtension;
    }

    public List<String> magicHex() {
        return magicHex;
    }

    /** 客户端可声明的扩展名别名（{@code .jpeg} 与 {@code .jpg} 同指 image/jpeg）。 */
    public List<String> acceptedExtensions() {
        return acceptedExtensions;
    }

    public boolean acceptsExtension(String extension) {
        return extension != null && acceptedExtensions.contains(extension.toLowerCase(Locale.ROOT));
    }

    /** 单类型体积上限；全局还另有 {@link MediaPolicy#maxObjectBytes()} 兜底。 */
    public long maxBytes() {
        return maxBytes;
    }

    public boolean isImage() {
        return name().startsWith("IMAGE_");
    }

    /** 需要转码的类型：视频与音频。图片走缩略图，文档不投递任务。 */
    public boolean needsTranscode() {
        return this == VIDEO_MP4 || this == AUDIO_WAV || this == AUDIO_MP3;
    }

    public static MediaType byMime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
                .filter(type -> type.mime.equals(normalized)
                        || type.canonicalExtension.equals(normalized)
                        || type.acceptedExtensions.contains(normalized))
                .findFirst()
                .orElse(null);
    }
}
