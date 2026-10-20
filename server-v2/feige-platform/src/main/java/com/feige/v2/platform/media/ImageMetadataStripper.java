package com.feige.v2.platform.media;

import java.io.ByteArrayOutputStream;
import java.util.Locale;
import java.util.Optional;

/**
 * 图片隐私元数据剥离（V90 扩展）：在不重编码像素的前提下摘除
 * JPEG 的 EXIF/IPTC/XMP 段、PNG 的 {@code eXIf}/XMP 文本块、WebP 的 {@code EXIF}/{@code XMP } chunk。
 *
 * <p>V90 只覆盖 JPEG：手机直出的 PNG/WebP 同样可以携带 GPS/机型/拍摄时间（PNG 用
 * {@code eXIf} 块，WebP 用 RIFF 的 EXIF/XMP chunk），"公开图入库前剥离"的承诺在非 JPEG
 * 路径上是空的。本类按容器格式分派，JPEG 行为原样复用 {@link JpegMetadataStripper}，不重写。
 *
 * <p><b>失败安全</b>：任何结构越界/畸形返回 {@link Optional#empty()}，调用方沿用原始字节——
 * 宁可漏剥也不能把用户图片写坏。只有确认至少删掉一个元数据块且输出确实更短时才返回清洗结果。
 * 像素数据（JPEG SOS 之后、PNG 的 IDAT、WebP 的图像 chunk）一字节都不动。
 */
final class ImageMetadataStripper {

    private ImageMetadataStripper() {
    }

    /** 按魔数/容器类型分派；不在覆盖范围（GIF/BMP/视频/文档）返回 empty。 */
    static Optional<byte[]> strip(MediaType type, byte[] payload) {
        if (type == null || payload == null) {
            return Optional.empty();
        }
        return switch (type) {
            case IMAGE_JPEG -> JpegMetadataStripper.strip(payload);
            case IMAGE_PNG -> stripPng(payload);
            case IMAGE_WEBP -> stripWebp(payload);
            default -> Optional.empty();
        };
    }

    // ------------------------------------------------------------------ PNG

    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    /** PNG 隐私块：eXIf 携带 EXIF（GPS/机型），iTXt/zTXt/tEXt 里 XMP 关键字携带 XMP 元数据。 */
    private static Optional<byte[]> stripPng(byte[] png) {
        if (png.length < PNG_SIGNATURE.length + 12) {
            return Optional.empty();
        }
        for (int index = 0; index < PNG_SIGNATURE.length; index++) {
            if (png[index] != PNG_SIGNATURE[index]) {
                return Optional.empty();
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(png.length);
        out.writeBytes(PNG_SIGNATURE);
        boolean droppedAny = false;
        int index = PNG_SIGNATURE.length;
        try {
            while (index + 12 <= png.length) {
                int length = be32(png, index);
                if (length < 0 || index + 12 + length > png.length) {
                    return Optional.empty(); // 长度越界：畸形，放弃
                }
                String type = new String(png, index + 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
                byte[] data = new byte[length];
                System.arraycopy(png, index + 8, data, 0, length);
                if (isPngPrivacyChunk(type, data)) {
                    droppedAny = true;
                } else {
                    out.write(png, index, 12 + length); // length + type + data + crc 原样保留
                }
                index += 12 + length;
                if ("IEND".equals(type)) {
                    // IEND 之后的字节（有的工具会追加自定义数据）：原样保留，不参与判定
                    if (index < png.length) {
                        out.write(png, index, png.length - index);
                    }
                    // index 之后不再使用：直接 break 即可（给 index 赋 png.length 是死赋值，SpotBugs DLS）。
                    break;
                }
            }
        } catch (RuntimeException malformed) {
            return Optional.empty();
        }
        if (!droppedAny) {
            return Optional.empty();
        }
        byte[] cleaned = out.toByteArray();
        return cleaned.length < png.length ? Optional.of(cleaned) : Optional.empty();
    }

    private static boolean isPngPrivacyChunk(String type, byte[] data) {
        if ("eXIf".equals(type)) {
            return true;
        }
        if (!"iTXt".equals(type) && !"tEXt".equals(type) && !"zTXt".equals(type)) {
            return false;
        }
        // 文本块的 key 以 NUL 结尾；XMP 的规范 key 是 XML:com.adobe.xmp（大小写不敏感地兜底）。
        int zero = 0;
        while (zero < data.length && data[zero] != 0) {
            zero++;
        }
        String keyword = new String(data, 0, zero, java.nio.charset.StandardCharsets.ISO_8859_1);
        return keyword.toLowerCase(Locale.ROOT).startsWith("xml:com.adobe.xmp");
    }

    // ------------------------------------------------------------------ WebP

    private static Optional<byte[]> stripWebp(byte[] webp) {
        if (webp.length < 20
                || webp[0] != 'R' || webp[1] != 'I' || webp[2] != 'F' || webp[3] != 'F'
                || webp[8] != 'W' || webp[9] != 'E' || webp[10] != 'B' || webp[11] != 'P') {
            return Optional.empty();
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream(webp.length - 12);
        boolean droppedAny = false;
        // VP8X flags 字节：bit 0x08 = EXIF，bit 0x04 = XMP。剥掉 chunk 后必须同步清位，
        // 否则解码器仍会去找不存在的 EXIF/XMP chunk。
        int vp8xPayloadOffset = -1;
        int index = 12;
        try {
            while (index + 8 <= webp.length) {
                String fourCc = new String(webp, index, 4, java.nio.charset.StandardCharsets.US_ASCII);
                int size = le32(webp, index + 4);
                if (size < 0) {
                    return Optional.empty();
                }
                int padded = size + (size % 2); // RIFF chunk 按偶数字节对齐
                if (index + 8 + padded > webp.length) {
                    return Optional.empty(); // 越界：畸形，放弃
                }
                if ("VP8X".equals(fourCc) && size >= 1) {
                    vp8xPayloadOffset = body.size() + 8; // 输出流尚未写头部 12 字节，先记 chunk 内偏移
                }
                if ("EXIF".equals(fourCc) || "XMP ".equals(fourCc)) {
                    droppedAny = true;
                } else {
                    body.write(webp, index, 8 + padded);
                }
                index += 8 + padded;
            }
        } catch (RuntimeException malformed) {
            return Optional.empty();
        }
        if (!droppedAny || index != webp.length) {
            return Optional.empty();
        }
        byte[] chunks = body.toByteArray();
        if (vp8xPayloadOffset >= 0 && vp8xPayloadOffset < chunks.length) {
            chunks[vp8xPayloadOffset] = (byte) (chunks[vp8xPayloadOffset] & ~0x0C); // 清 EXIF|XMP 标志位
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(chunks.length + 12);
        out.writeBytes(new byte[] {'R', 'I', 'F', 'F'});
        writeLe32(out, chunks.length + 4); // "WEBP" + chunks
        out.writeBytes(new byte[] {'W', 'E', 'B', 'P'});
        out.writeBytes(chunks);
        byte[] cleaned = out.toByteArray();
        return cleaned.length < webp.length ? Optional.of(cleaned) : Optional.empty();
    }

    // ------------------------------------------------------------------ 小端/大端工具

    private static int be32(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    private static int le32(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16) | ((data[offset + 3] & 0xFF) << 24);
    }

    private static void writeLe32(ByteArrayOutputStream out, int value) {
        out.write(value & 0xFF);
        out.write((value >>> 8) & 0xFF);
        out.write((value >>> 16) & 0xFF);
        out.write((value >>> 24) & 0xFF);
    }
}
