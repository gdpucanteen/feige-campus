package com.feige.v2.infrastructure.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.feige.v2.kernel.error.ErrorCode;

final class VerificationImage {
    private static final long MAX_PIXELS = 16_000_000L;
    private static final int MAX_SIDE = 8192;

    static String inspect(byte[] bytes) {
        if (bytes.length < 12) throw invalid();
        boolean png = ByteBuffer.wrap(bytes).getLong() == 0x89504e470d0a1a0aL;
        boolean jpeg = (bytes[0] & 255) == 255 && (bytes[1] & 255) == 216 && (bytes[2] & 255) == 255;
        if (!png && !jpeg) throw invalid();
        // JDK readers may recover incomplete image streams. Require the end marker as well.
        if (png && (ByteBuffer.wrap(bytes, bytes.length - 12, 12).getLong() != 0x0000000049454e44L
                || ByteBuffer.wrap(bytes, bytes.length - 4, 4).getInt() != 0xae426082)) throw invalid();
        if (jpeg && ((bytes[bytes.length - 2] & 255) != 255 || (bytes[bytes.length - 1] & 255) != 217)) throw invalid();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw invalid();
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!(png ? "png" : "jpeg").equals(format)) throw invalid();
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE
                        || (long) width * height > MAX_PIXELS) throw invalid();
                reader.addIIOReadWarningListener((source, warning) -> { throw invalid(); });
                reader.read(0).flush();
                return png ? "image/png" : "image/jpeg";
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException invalidImage) {
            throw invalid();
        }
    }

    static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException(unsupported);
        }
    }

    private static RuntimeException invalid() {
        return ErrorCode.VALIDATION_FAILED.of("材料必须是完整的 JPEG 或 PNG 图片，最长边 8192，最多 1600 万像素");
    }
}
