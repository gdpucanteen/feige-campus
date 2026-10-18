package com.feige.v2.platform.media;

import java.io.ByteArrayOutputStream;
import java.util.Optional;

/**
 * JPEG 隐私元数据剥离器：在<b>不重编码像素</b>的前提下丢掉 EXIF / IPTC / XMP / 注释段。
 *
 * <p>为什么手写字节手术而不是 {@code ImageIO} 重编码：
 * <ul>
 *   <li>{@code ImageIO#write} 会把 JPEG 解码成位图再重新 DCT 压缩——既慢又有代际损失，
 *       与"不要改变图片质量"相违；重编码还可能改变子采样、丢 ICC 颜色，导致肉眼色差。</li>
 *   <li>EXIF/GPS/机型/拍摄时间只住在 APPn 与 COM 段里，<b>像素熵数据（SOS 之后）一字节都不用动</b>。
 *       按 marker 链把这些段整段摘除，图像比特流原样保留，画质零损失、尺寸零变化。</li>
 *   <li>本仓库已有手写 JPEG marker 链解析先例（{@link MediaImageInspector}），不引第三方库。</li>
 * </ul>
 *
 * <p>摘除清单（隐私敏感段）：
 * <ul>
 *   <li><b>APP1 (0xFFE1)</b>：EXIF（GPS 坐标、相机/手机机型、拍摄时间、缩略图）+ XMP。</li>
 *   <li><b>APP13 (0xFFED)</b>：Photoshop IPTC（作者/版权/来源）。</li>
 *   <li><b>APP14 (0xFFEE)</b>：Adobe 标记（非解码必需）。</li>
 *   <li><b>COM (0xFFFE)</b>：用户注释。</li>
 * </ul>
 * 保留段：APP0(JFIF，解码器必需)、APP2(ICC_PROFILE，颜色)、DQT/DHT/SOF/DRI 等编码段，
 * 以及 SOS 之后的全部熵数据与 EOI。
 *
 * <p><b>失败安全</b>：marker 链一旦越界/畸形，返回 {@link Optional#empty()}，调用方沿用原始字节——
 * 宁可漏剥也不能把图写坏。只有确认摘到了至少一个隐私段时才返回清洗结果。
 */
final class JpegMetadataStripper {

    private JpegMetadataStripper() {
    }

    /** SOI。 */
    private static final int SOI = 0xD8;
    /** EOI。 */
    private static final int EOI = 0xD9;
    /** TEM（临时 standalone，无长度）。 */
    private static final int TEM = 0x01;
    /** Start of scan：其后是熵编码数据，不再走 marker 链。 */
    private static final int SOS = 0xDA;

    /** 摘除清单：EXIF/XMP、IPTC、Adobe、注释。 */
    private static boolean isPrivacySegment(int marker) {
        return marker == 0xE1   // APP1 EXIF / XMP
                || marker == 0xED   // APP13 Photoshop IPTC
                || marker == 0xEE   // APP14 Adobe
                || marker == 0xFE; // COM
    }

    /**
     * 剥离 JPEG 隐私元数据。
     *
     * @param jpeg 原始 JPEG 字节（已通过魔数 sniff 校验为 image/jpeg）
     * @return 清洗后的字节；若没有可摘的隐私段或文件畸形则为 {@link Optional#empty()}（调用方沿用原字节）
     */
    static Optional<byte[]> strip(byte[] jpeg) {
        if (jpeg == null || jpeg.length < 4
                || (jpeg[0] & 0xFF) != 0xFF || (jpeg[1] & 0xFF) != SOI) {
            return Optional.empty();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(jpeg.length);
        boolean droppedAny = false;
        int i = 2;
        try {
            out.write(0xFF);
            out.write(SOI);
            while (i + 1 < jpeg.length) {
                if ((jpeg[i] & 0xFF) != 0xFF) {
                    i++; // 段间填充字节，规范允许
                    continue;
                }
                int marker = jpeg[i + 1] & 0xFF;
                if (marker == 0xFF) {
                    i++; // 连续填充
                    continue;
                }
                // standalone：SOI/EOI/TEM/RSTn(0xD0..0xD7) 无长度字段
                if (marker == SOI || marker == EOI || marker == TEM
                        || (marker >= 0xD0 && marker <= 0xD7)) {
                    out.write(0xFF);
                    out.write(marker);
                    i += 2;
                    if (marker == EOI) {
                        break;
                    }
                    continue;
                }
                if (i + 4 > jpeg.length) {
                    return Optional.empty(); // 段头不完整：畸形，放弃
                }
                int segmentLength = ((jpeg[i + 2] & 0xFF) << 8) | (jpeg[i + 3] & 0xFF);
                if (segmentLength < 2 || i + 2 + segmentLength > jpeg.length) {
                    return Optional.empty(); // 越界：畸形，放弃
                }
                if (marker == SOS) {
                    // SOS 段头 + 其后全部熵数据直到 EOI，原样拷贝
                    out.write(jpeg, i, jpeg.length - i);
                    i = jpeg.length;
                    break;
                }
                if (isPrivacySegment(marker)) {
                    droppedAny = true; // 整段丢弃
                } else {
                    out.write(jpeg, i, 2 + segmentLength); // marker + length + payload
                }
                i += 2 + segmentLength;
            }
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
        if (!droppedAny) {
            return Optional.empty();
        }
        byte[] cleaned = out.toByteArray();
        // 双保险：清洗结果必须仍是合法 JPEG 头且不比原图大（只删段不应变长）
        if (cleaned.length < 2 || (cleaned[0] & 0xFF) != 0xFF || (cleaned[1] & 0xFF) != SOI
                || cleaned.length >= jpeg.length) {
            return Optional.empty();
        }
        return Optional.of(cleaned);
    }
}
