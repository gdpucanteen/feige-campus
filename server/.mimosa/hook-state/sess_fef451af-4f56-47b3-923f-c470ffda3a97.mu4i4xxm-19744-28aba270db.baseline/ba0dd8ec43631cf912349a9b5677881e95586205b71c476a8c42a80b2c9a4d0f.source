package com.feige.service;

import com.feige.service.domain.user.util.UserLevelUtil;
import com.feige.service.domain.user.util.UserLevelUtil.LevelInfo;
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
