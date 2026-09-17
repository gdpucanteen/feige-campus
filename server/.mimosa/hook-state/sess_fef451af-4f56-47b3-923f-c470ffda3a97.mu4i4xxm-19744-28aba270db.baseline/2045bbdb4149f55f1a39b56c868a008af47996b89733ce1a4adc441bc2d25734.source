package com.feige.service.domain.content.util;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Y2: 图片处理工具 — 压缩 + 水印
 *
 * 功能:
 * 1. 图片压缩（按目标宽高等比缩放）
 * 2. 添加水印文字
 * 3. 格式转换（输出JPEG）
 */
public final class ImageProcessingUtil {

    private ImageProcessingUtil() {}

    /** 默认最大宽度 */
    private static final int MAX_WIDTH = 1920;
    /** 默认压缩质量 (0-1) */
    private static final float DEFAULT_QUALITY = 0.85f;
    /** 水印文字 */
    private static final String WATERMARK = "肥哥校园";

    /**
     * D-3修复: 像素炸弹防护上限 — 解码前通过 ImageReader 预读宽高，
     * 超过 6400 万像素（≈8000x8000）直接拒绝，防止 ImageIO.read 分配超大位图打爆堆。
     * 当前链路虽为服务端死代码（仅测试引用），但一旦接入必须先过此防线。
     */
    private static final long MAX_PIXELS = 64_000_000L;

    /**
     * 压缩图片并添加水印
     * @param inputStream 原始图片输入流
     * @param maxWidth 目标最大宽度（像素），0表示使用默认值
     * @param addWatermark 是否添加水印
     * @return 压缩后的JPEG字节数组
     */
    public static byte[] compressAndWatermark(InputStream inputStream, int maxWidth, boolean addWatermark) throws Exception {
        // D-3修复: 预检与解码使用两个独立流（ImageReader dispose 会 flush 共享流，复用会抛
        // "pos < flushedPos"）；输入为内存字节，本工具本身就是内存内处理语义
        byte[] source = inputStream.readAllBytes();
        ensureWithinPixelLimit(new java.io.ByteArrayInputStream(source));
        BufferedImage original = ImageIO.read(new java.io.ByteArrayInputStream(source));
        if (original == null) {
            throw new IllegalArgumentException("无法读取图片");
        }

        int targetWidth = maxWidth > 0 ? maxWidth : MAX_WIDTH;
        // 等比缩放
        int width = original.getWidth();
        int height = original.getHeight();
        if (width > targetWidth) {
            height = (int) ((double) targetWidth / width * height);
            width = targetWidth;
        }

        // 创建压缩后的图片
        BufferedImage compressed = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = compressed.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.drawImage(original, 0, 0, width, height, null);

        // 添加水印
        if (addWatermark) {
            Font font = new Font("SansSerif", Font.PLAIN, Math.max(12, width / 40));
            g2d.setFont(font);
            g2d.setColor(new Color(255, 255, 255, 128));
            int x = width - font.getSize() * WATERMARK.length() - 20;
            int y = height - 20;
            g2d.drawString(WATERMARK, x, y);
        }

        g2d.dispose();

        // 输出为JPEG
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(compressed, "jpg", baos);
        return baos.toByteArray();
    }

    /**
     * D-3修复: 预读图片宽高并校验像素总量上限（不整图解码）。
     * 超限抛 IllegalArgumentException，调用方应转 400 而非 500。
     */
    private static void ensureWithinPixelLimit(java.io.InputStream source) throws Exception {
        javax.imageio.stream.ImageInputStream imageStream = ImageIO.createImageInputStream(source);
        if (imageStream == null) {
            return; // 交给后续 ImageIO.read 抛"无法读取图片"
        }
        java.util.Iterator<javax.imageio.ImageReader> readers = ImageIO.getImageReaders(imageStream);
        if (!readers.hasNext()) {
            return; // 交给后续 ImageIO.read 抛"无法读取图片"
        }
        javax.imageio.ImageReader reader = readers.next();
        try {
            reader.setInput(imageStream);
            int width = reader.getWidth(0);
            int height = reader.getHeight(0);
            if (width > 0 && height > 0 && (long) width * height > MAX_PIXELS) {
                throw new IllegalArgumentException("图片分辨率超过限制: " + width + "x" + height);
            }
        } finally {
            reader.dispose();
            imageStream.close();
        }
    }

    /**
     * 获取图片尺寸信息
     */
    public static int[] getImageSize(InputStream inputStream) throws Exception {
        BufferedImage image = ImageIO.read(inputStream);
        if (image == null) return new int[]{0, 0};
        return new int[]{image.getWidth(), image.getHeight()};
    }
}
