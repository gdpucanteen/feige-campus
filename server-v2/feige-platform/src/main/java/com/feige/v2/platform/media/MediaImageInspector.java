package com.feige.v2.platform.media;

import java.nio.ByteBuffer;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 图片头部体检：只解析文件头拿宽高，**不解码像素**——决定这张图能不能进系统。
 *
 * <p>为什么必须有：魔数校验（{@link MediaTypeSniffer}）只证明"文件头几个字节像图片"，
 * 不证明"这张图是安全的"。一张声明 65535×65535 的 PNG 只有几十字节，浏览器/客户端
 * 一解码就是数 GB 内存——这就是像素炸弹。体积上限管不住它（文件本身很小），
 * 所以按行业对象存储网关的标准做法，在受理时按格式解析头部宽高，超过策略即拒绝。
 *
 * <p>安全边界：{@code getWidth/getHeight} 只读头部结构，不解码位图，因此解析器本身
 * 不会被炸弹伤害；所有读取都做长度预检，截断文件返回 null（→ MEDIA_REJECTED）。
 *
 * <p>支持范围 = 白名单里的 5 种图片格式（PNG/JPEG/GIF/BMP/WebP），每种一个手写头部
 * 解析器（不引第三方库，头部结构都是公开规范）：
 * <ul>
 *   <li>PNG：IHDR 固定偏移，4 字节大端宽/高；</li>
 *   <li>JPEG：走 marker 链找到 SOF0~SOF15（跳过 APPn/EXIF/DHT 等段），帧头里 2 字节大端宽/高；</li>
 *   <li>GIF：逻辑屏幕描述符，6/8 偏移各 2 字节小端；</li>
 *   <li>BMP：DIB 头 18/22 偏移 4 字节小端（负高度 = 自顶向下，取绝对值）；</li>
 *   <li>WebP：RIFF 分 chunk——VP8X/VP8/VP8L 三种容器的宽高编法各按规范解。</li>
 * </ul>
 */
final class MediaImageInspector {

    /** JPEG SOF 段payload里高度/宽度相对段数据起点的偏移。 */
    private static final int JPEG_SOF_HEIGHT_OFFSET = 1;
    private static final int JPEG_SOF_WIDTH_OFFSET = 3;

    private MediaImageInspector() {
    }

    /**
     * 图片类型的宽高必须在策略内；非图片类型返回 null（放行，不在这条防线内）。
     *
     * @param maxPixels     总像素上限（宽 × 高），防像素炸弹
     * @param maxDimension  单边像素上限，防 1×4 亿这种绕开总像素但压垮解码器的形状
     * @return 解析出的宽高（非图片为 null）；调用方可忽略
     */
    static Dimensions requireWithinLimits(MediaType type, byte[] payload, long maxPixels, int maxDimension) {
        if (type == null || !type.isImage() || payload == null) {
            return null;
        }
        Dimensions parsed = parse(type, payload);
        if (parsed == null) {
            throw ErrorCode.MEDIA_REJECTED.of("无法解析图片头部宽高，文件可能损坏: " + type.mime());
        }
        if (parsed.width() < 1 || parsed.height() < 1) {
            throw ErrorCode.MEDIA_REJECTED.of("图片宽高非法: "
                    + parsed.width() + "x" + parsed.height());
        }
        if (parsed.width() > maxDimension || parsed.height() > maxDimension) {
            throw ErrorCode.MEDIA_REJECTED.of("图片单边像素超限（上限 " + maxDimension + "）: "
                    + parsed.width() + "x" + parsed.height());
        }
        if ((long) parsed.width() * parsed.height() > maxPixels) {
            throw ErrorCode.MEDIA_REJECTED.of("图片总像素超限（上限 " + maxPixels + "）: "
                    + parsed.width() + "x" + parsed.height());
        }
        return parsed;
    }

    /** 解析出的宽高（像素）。 */
    record Dimensions(int width, int height) {
    }

    private static Dimensions parse(MediaType type, byte[] payload) {
        return switch (type) {
            case IMAGE_PNG -> png(payload);
            case IMAGE_JPEG -> jpeg(payload);
            case IMAGE_GIF -> gif(payload);
            case IMAGE_BMP -> bmp(payload);
            case IMAGE_WEBP -> webp(payload);
            default -> null;
        };
    }

    /** PNG：8 字节签名 + 4 字节长度 + "IHDR"，宽高在偏移 16/20，各大端 4 字节。 */
    private static Dimensions png(byte[] payload) {
        if (payload.length < 24) {
            return null;
        }
        int width = be32(payload, 16);
        int height = be32(payload, 20);
        return width > 0 && height > 0 ? new Dimensions(width, height) : null;
    }

    /**
     * JPEG：从 offset 2 开始走 marker 链。standalone marker（SOI/EOI/TEM/RSTn）无长度，
     * 其余 marker 后跟 2 字节大端段长；遇到 SOF0~SOF15（剔除 DHT/JPEGExtensions/DAC）
     * 即帧头：precision 1 字节、高度 2 字节、宽度 2 字节（均为大端）。
     */
    private static Dimensions jpeg(byte[] payload) {
        if (payload.length < 4 || (payload[0] & 0xFF) != 0xFF || (payload[1] & 0xFF) != 0xD8) {
            return null;
        }
        int index = 2;
        while (index + 1 < payload.length) {
            if ((payload[index] & 0xFF) != 0xFF) {
                index++; // 段间填充字节，规范允许
                continue;
            }
            int marker = payload[index + 1] & 0xFF;
            if (marker == 0xFF) {
                index++; // 连续填充
                continue;
            }
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01
                    || (marker >= 0xD0 && marker <= 0xD7)) {
                index += 2; // standalone marker，无长度字段
                continue;
            }
            if (index + 4 > payload.length) {
                return null;
            }
            int segmentLength = be16(payload, index + 2);
            if (segmentLength < 2 || index + 2 + segmentLength > payload.length) {
                return null;
            }
            if (isStartOfFrame(marker)) {
                if (index + 9 > payload.length) {
                    return null;
                }
                int height = be16(payload, index + 2 + 2 + JPEG_SOF_HEIGHT_OFFSET);
                int width = be16(payload, index + 2 + 2 + JPEG_SOF_WIDTH_OFFSET);
                return new Dimensions(width, height);
            }
            index += 2 + segmentLength;
        }
        return null;
    }

    /** SOF0~SOF15 里剔除 DHT(C4)/JPEG 扩展(C8)/DAC(CC)——这三个不是帧头。 */
    private static boolean isStartOfFrame(int marker) {
        return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
    }

    /** GIF：签名 6 字节 + 逻辑屏幕宽/高各 2 字节小端。 */
    private static Dimensions gif(byte[] payload) {
        if (payload.length < 10) {
            return null;
        }
        int width = le16(payload, 6);
        int height = le16(payload, 8);
        return width > 0 && height > 0 ? new Dimensions(width, height) : null;
    }

    /** BMP：BITMAPFILEHEADER 14 字节后接 DIB 头，宽 18/高 22 偏移各 4 字节小端；负高度 = 自顶向下。 */
    private static Dimensions bmp(byte[] payload) {
        if (payload.length < 26) {
            return null;
        }
        int width = Math.abs(le32(payload, 18));
        int height = Math.abs(le32(payload, 22));
        return width > 0 && height > 0 ? new Dimensions(width, height) : null;
    }

    /**
     * WebP：RIFF 容器，"WEBP" 后按 4CC 分三种（各分支自行做长度预检，短输入返回 null
     * 而不是让读数组越界——畸形文件必须走 MEDIA_REJECTED，不能变成 500）：
     * <ul>
     *   <li>VP8X（扩展格式）：chunk 头 8 字节（4CC + size）后，flags(4) + 画布宽高各 3 字节小端（存 -1）；</li>
     *   <li>VP8&nbsp;（有损）：chunk 头后 帧Tag(3) + 同步码(3)，宽高各 2 字节小端且各屏蔽高位 2 位（14 位有效）；</li>
     *   <li>VP8L（无损）：chunk 头后 1 字节签名 0x2F，再跟 32 位小端打包：低 14 位宽-1、次 14 位高-1。</li>
     * </ul>
     */
    private static Dimensions webp(byte[] payload) {
        if (payload.length < 20) {
            return null;
        }
        String fourCc = new String(payload, 12, 4, java.nio.charset.StandardCharsets.US_ASCII);
        return switch (fourCc) {
            case "VP8X" -> {
                if (payload.length < 30) {
                    yield null;
                }
                int width = (le24(payload, 24) & 0xFF_FFFF) + 1;
                int height = (le24(payload, 27) & 0xFF_FFFF) + 1;
                yield new Dimensions(width, height);
            }
            case "VP8 " -> {
                if (payload.length < 30) {
                    yield null;
                }
                int width = (le16(payload, 26) & 0x3FFF) + 1;
                int height = (le16(payload, 28) & 0x3FFF) + 1;
                yield new Dimensions(width, height);
            }
            case "VP8L" -> {
                if (payload.length < 25 || (payload[20] & 0xFF) != 0x2F) {
                    yield null;
                }
                int bits = le32(payload, 21);
                int width = (bits & 0x3FFF) + 1;
                int height = ((bits >>> 14) & 0x3FFF) + 1;
                yield new Dimensions(width, height);
            }
            default -> null;
        };
    }

    private static int be16(byte[] payload, int offset) {
        return u16(payload[offset], payload[offset + 1]);
    }

    private static int le16(byte[] payload, int offset) {
        return u16(payload[offset + 1], payload[offset]);
    }

    private static int u16(byte high, byte low) {
        return ((high & 0xFF) << 8) | (low & 0xFF);
    }

    private static int be32(byte[] payload, int offset) {
        return ByteBuffer.wrap(payload, offset, 4).getInt();
    }

    /** 小端 32 位：ByteBuffer 默认大端，这里手工按位拼，别写成 getInt 的复制品。 */
    private static int le32(byte[] payload, int offset) {
        return (payload[offset] & 0xFF)
                | ((payload[offset + 1] & 0xFF) << 8)
                | ((payload[offset + 2] & 0xFF) << 16)
                | ((payload[offset + 3] & 0xFF) << 24);
    }

    private static int le24(byte[] payload, int offset) {
        return (payload[offset] & 0xFF) | ((payload[offset + 1] & 0xFF) << 8)
                | ((payload[offset + 2] & 0xFF) << 16);
    }
}
