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
     * 压缩图片并添加水印
     * @param inputStream 原始图片输入流
     * @param maxWidth 目标最大宽度（像素），0表示使用默认值
     * @param addWatermark 是否添加水印
     * @return 压缩后的JPEG字节数组
     */
    public static byte[] compressAndWatermark(InputStream inputStream, int maxWidth, boolean addWatermark) throws Exception {
        BufferedImage original = ImageIO.read(inputStream);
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
     * 获取图片尺寸信息
     */
    public static int[] getImageSize(InputStream inputStream) throws Exception {
        BufferedImage image = ImageIO.read(inputStream);
        if (image == null) return new int[]{0, 0};
        return new int[]{image.getWidth(), image.getHeight()};
    }
}
