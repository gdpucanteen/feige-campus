package com.feige.service;

import com.feige.service.domain.user.util.UserLevelUtil;
import com.feige.service.domain.user.util.UserLevelUtil.LevelInfo;
import main.java.com.feige.service.domain.content.util.SpamDetectionUtil;
import main.java.com.feige.service.domain.content.util.SpamDetectionUtil.SpamResult;
import main.java.com.feige.service.domain.content.util.XssProtectionUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import javax.imageio.ImageIO;

import com.feige.service.domain.content.util.ImageProcessingUtil;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 未覆盖 Service/工具类补充测试 — 提升 JaCoCo 覆盖率
 */
@Tag("unit")
@DisplayName("未覆盖类补充测试")
class UncoveredServiceTest {

    // ==================== UserLevelUtil ====================

    @Nested
    @DisplayName("UserLevelUtil 用户等级工具")
    class UserLevelUtilTest {

        @Test
        @DisplayName("0分返回Lv1新生")
        void level0_returnsLv1() {
            LevelInfo info = UserLevelUtil.getLevelInfo(0);
            assertEquals(1, info.getLevel());
            assertEquals("新生", info.getTitle());
            assertFalse(info.isMaxLevel());
        }

        @Test
        @DisplayName("100分返回Lv2活跃")
        void level100_returnsLv2() {
            LevelInfo info = UserLevelUtil.getLevelInfo(100);
            assertEquals(2, info.getLevel());
            assertEquals("活跃", info.getTitle());
        }

        @Test
        @DisplayName("300分返回Lv3达人")
        void level300_returnsLv3() {
            LevelInfo info = UserLevelUtil.getLevelInfo(300);
            assertEquals(3, info.getLevel());
            assertEquals("达人", info.getTitle());
        }

        @Test
        @DisplayName("700分返回Lv4意见领袖")
        void level700_returnsLv4() {
            LevelInfo info = UserLevelUtil.getLevelInfo(700);
            assertEquals(4, info.getLevel());
        }

        @Test
        @DisplayName("1500分返回Lv5校园红人")
        void level1500_returnsLv5() {
            LevelInfo info = UserLevelUtil.getLevelInfo(1500);
            assertEquals(5, info.getLevel());
        }

        @Test
        @DisplayName("3000分返回Lv6传奇")
        void level3000_returnsLv6() {
            LevelInfo info = UserLevelUtil.getLevelInfo(3000);
            assertEquals(6, info.getLevel());
        }

        @Test
        @DisplayName("6000分返回Lv7肥哥满级")
        void level6000_returnsLv7MaxLevel() {
            LevelInfo info = UserLevelUtil.getLevelInfo(6000);
            assertEquals(7, info.getLevel());
            assertEquals("肥哥", info.getTitle());
            assertTrue(info.isMaxLevel());
            assertEquals(-1, info.getNextLevelScore());
            assertEquals(0, info.getNextLevelNeeded());
        }

        @Test
        @DisplayName("中间分数进度计算正确")
        void midScore_progressCorrect() {
            LevelInfo info = UserLevelUtil.getLevelInfo(200);
            assertEquals(2, info.getLevel());
            assertTrue(info.getProgressPercent() > 0);
            assertTrue(info.getProgressPercent() <= 100);
            assertTrue(info.getNextLevelNeeded() > 0);
        }

        @Test
        @DisplayName("负分兜底返回Lv1")
        void negativeScore_returnsLv1() {
            LevelInfo info = UserLevelUtil.getLevelInfo(-100);
            assertEquals(1, info.getLevel());
        }

        @Test
        @DisplayName("超大分数返回满级")
        void hugeScore_returnsMaxLevel() {
            LevelInfo info = UserLevelUtil.getLevelInfo(Integer.MAX_VALUE);
            assertEquals(7, info.getLevel());
            assertTrue(info.isMaxLevel());
        }
    }

    // ==================== SpamDetectionUtil ====================

    @Nested
    @DisplayName("SpamDetectionUtil 垃圾内容检测")
    class SpamDetectionUtilTest {

        @Test
        @DisplayName("null文本返回安全")
        void detect_null_returnsSafe() {
            SpamResult result = SpamDetectionUtil.detect(null);
            assertFalse(result.isSpam());
            assertEquals(0, result.getRiskLevel());
        }

        @Test
        @DisplayName("空文本返回安全")
        void detect_empty_returnsSafe() {
            SpamResult result = SpamDetectionUtil.detect("");
            assertFalse(result.isSpam());
        }

        @Test
        @DisplayName("检测到微信引流关键词返回高风险")
        void detect_weChatKeyword_returnsHighRisk() {
            SpamResult result = SpamDetectionUtil.detect("加微信领红包");
            assertTrue(result.isSpam());
            assertEquals(3, result.getRiskLevel());
            assertTrue(result.getReason().contains("加微信"));
        }

        @Test
        @DisplayName("检测到敏感词返回中风险")
        void detect_sensitiveWord_returnsMediumRisk() {
            SpamResult result = SpamDetectionUtil.detect("这是一个赌博网站");
            assertTrue(result.isSpam());
            assertEquals(2, result.getRiskLevel());
        }

        @Test
        @DisplayName("多个链接判定为广告")
        void detect_multipleUrls_returnsAd() {
            SpamResult result = SpamDetectionUtil.detect("访问 http://a.com 和 http://b.com 选购");
            assertTrue(result.isSpam());
            assertEquals(2, result.getRiskLevel());
        }

        @Test
        @DisplayName("单个链接不判定为广告")
        void detect_singleUrl_returnsSafe() {
            SpamResult result = SpamDetectionUtil.detect("参考这个链接 http://example.com 学习");
            assertFalse(result.isSpam());
        }

        @Test
        @DisplayName("大量重复字符判定为垃圾")
        void detect_repeatedChars_returnsSpam() {
            SpamResult result = SpamDetectionUtil.detect("啊啊啊啊啊啊啊啊啊啊啊啊啊啊啊啊");
            assertTrue(result.isSpam());
            assertEquals(1, result.getRiskLevel());
        }

        @Test
        @DisplayName("正常文本返回安全")
        void detect_normalText_returnsSafe() {
            SpamResult result = SpamDetectionUtil.detect("今天天气真好，适合出去玩");
            assertFalse(result.isSpam());
        }

        @Test
        @DisplayName("乱码内容判定为垃圾")
        void detect_garbledText_returnsSpam() {
            String garbled = "正常文字" + "!@#$%^&*()!@#$%^&*()!@#$%^&*()!@#$%";
            SpamResult result = SpamDetectionUtil.detect(garbled);
            assertTrue(result.isSpam());
        }

        @Test
        @DisplayName("QQ群引流检测")
        void detect_qqGroup_returnsSpam() {
            SpamResult result = SpamDetectionUtil.detect("加QQ群123456789");
            assertTrue(result.isSpam());
        }
    }

    // ==================== XssProtectionUtil ====================

    @Nested
    @DisplayName("XssProtectionUtil XSS防护工具")
    class XssProtectionUtilTest {

        @Test
        @DisplayName("HTML转义-特殊字符正确替换")
        void escapeHtml_specialChars() {
            String result = XssProtectionUtil.escapeHtml("<script>alert('xss')</script>");
            assertTrue(result.contains("&lt;script&gt;"));
            assertFalse(result.contains("<script>"));
        }

        @Test
        @DisplayName("HTML转义-null和空字符串")
        void escapeHtml_nullAndEmpty() {
            assertNull(XssProtectionUtil.escapeHtml(null));
            assertEquals("", XssProtectionUtil.escapeHtml(""));
        }

        @Test
        @DisplayName("sanitizeHtml-移除危险标签")
        void sanitizeHtml_removesDangerousTags() {
            String result = XssProtectionUtil.sanitizeHtml("<script>alert(1)</script><p>safe</p>");
            assertFalse(result.contains("<script>"));
            assertTrue(result.contains("<p>safe</p>"));
        }

        @Test
        @DisplayName("sanitizeHtml-移除危险属性")
        void sanitizeHtml_removesDangerousAttrs() {
            String result = XssProtectionUtil.sanitizeHtml("<div onclick=\"alert(1)\">text</div>");
            assertFalse(result.contains("onclick"));
        }

        @Test
        @DisplayName("containsSqlInjection-检测UNION注入")
        void containsSqlInjection_union() {
            assertTrue(XssProtectionUtil.containsSqlInjection("1 UNION SELECT * FROM users"));
        }

        @Test
        @DisplayName("containsSqlInjection-正常文本返回false")
        void containsSqlInjection_normalText() {
            assertFalse(XssProtectionUtil.containsSqlInjection("hello world"));
        }

        @Test
        @DisplayName("containsXss-检测script标签")
        void containsXss_scriptTag() {
            assertTrue(XssProtectionUtil.containsXss("<script>alert(1)</script>"));
        }

        @Test
        @DisplayName("containsXss-正常文本返回false")
        void containsXss_normalText() {
            assertFalse(XssProtectionUtil.containsXss("hello world"));
        }

        @Test
        @DisplayName("cleanInput-综合净化")
        void cleanInput_comprehensive() {
            String result = XssProtectionUtil.cleanInput("<script>x</script>Hello");
            assertNotNull(result);
            assertFalse(result.contains("<script"));
        }

        @Test
        @DisplayName("truncate-截断过长输入")
        void truncate_longInput() {
            assertEquals("abc", XssProtectionUtil.truncate("abcdef", 3));
        }

        @Test
        @DisplayName("truncate-短输入不截断")
        void truncate_shortInput() {
            assertEquals("abc", XssProtectionUtil.truncate("abc", 10));
        }

        @Test
        @DisplayName("truncate-null返回null")
        void truncate_null() {
            assertNull(XssProtectionUtil.truncate(null, 10));
        }

        @Test
        @DisplayName("removeInvisibleChars-移除控制字符")
        void removeInvisibleChars_controlChars() {
            String result = XssProtectionUtil.removeInvisibleChars("hello\u0000world\u0007");
            assertEquals("helloworld", result);
        }

        @Test
        @DisplayName("processInput-综合处理")
        void processInput_comprehensive() {
            String result = XssProtectionUtil.processInput("<script>x</script>Hello\u0000World", 100);
            assertNotNull(result);
            assertFalse(result.contains("<script"));
            assertFalse(result.contains("\u0000"));
        }
    }

    // ==================== ImageProcessingUtil ====================

    @Nested
    @DisplayName("ImageProcessingUtil 图片处理工具")
    class ImageProcessingUtilTest {

        @Test
        @DisplayName("compressAndWatermark-正常压缩并添加水印")
        void compressAndWatermark_normal() throws Exception {
            // 创建一个简单的测试图片
            BufferedImage img = new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", baos);
            InputStream input = new ByteArrayInputStream(baos.toByteArray());

            byte[] result = ImageProcessingUtil.compressAndWatermark(input, 50, true);
            assertNotNull(result);
            assertTrue(result.length > 0);
        }

        @Test
        @DisplayName("compressAndWatermark-不添加水印")
        void compressAndWatermark_noWatermark() throws Exception {
            BufferedImage img = new BufferedImage(200, 150, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", baos);
            InputStream input = new ByteArrayInputStream(baos.toByteArray());

            byte[] result = ImageProcessingUtil.compressAndWatermark(input, 0, false);
            assertNotNull(result);
            assertTrue(result.length > 0);
        }

        @Test
        @DisplayName("compressAndWatermark-无法读取图片抛出异常")
        void compressAndWatermark_invalidImage_throws() {
            InputStream input = new ByteArrayInputStream("not an image".getBytes());
            assertThrows(IllegalArgumentException.class,
                () -> ImageProcessingUtil.compressAndWatermark(input, 100, false));
        }

        @Test
        @DisplayName("getImageSize-正常获取尺寸")
        void getImageSize_normal() throws Exception {
            BufferedImage img = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(img, "png", baos);
            InputStream input = new ByteArrayInputStream(baos.toByteArray());

            int[] size = ImageProcessingUtil.getImageSize(input);
            assertEquals(300, size[0]);
            assertEquals(200, size[1]);
        }

        @Test
        @DisplayName("getImageSize-无效图片返回0,0")
        void getImageSize_invalidImage_returnsZeros() throws Exception {
            InputStream input = new ByteArrayInputStream("not an image".getBytes());
            int[] size = ImageProcessingUtil.getImageSize(input);
            assertEquals(0, size[0]);
            assertEquals(0, size[1]);
        }
    }
}
