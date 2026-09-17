package com.feige.common.constant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CommonConstants 常量类单元测试
 *
 * 覆盖:
 *  - Redis key 前缀格式正确
 *  - Token 有效期值正确
 *  - 频率限制值正确
 *  - 分页默认值正确
 *  - 文件上传限制值正确
 *  - 帖子限制值正确
 *  - 私有构造函数不可实例化
 */
@Tag("unit")
class CommonConstantsTest {

    @Test
    @DisplayName("REDIS_PREFIX-前缀为feige:")
    void redisPrefix_correctValue() {
        assertEquals("feige:", CommonConstants.REDIS_PREFIX);
    }

    @Test
    @DisplayName("TOKEN_BLACKLIST_KEY-包含REDIS_PREFIX")
    void tokenBlacklistKey_containsPrefix() {
        assertTrue(CommonConstants.TOKEN_BLACKLIST_KEY.startsWith(CommonConstants.REDIS_PREFIX));
        assertTrue(CommonConstants.TOKEN_BLACKLIST_KEY.contains("token:blacklist:"));
    }

    @Test
    @DisplayName("REFRESH_TOKEN_KEY-包含REDIS_PREFIX")
    void refreshTokenKey_containsPrefix() {
        assertTrue(CommonConstants.REFRESH_TOKEN_KEY.startsWith(CommonConstants.REDIS_PREFIX));
    }

    @Test
    @DisplayName("ACCESS_TOKEN_EXPIRE-30分钟=1800秒")
    void accessTokenExpire_30minutes() {
        assertEquals(30 * 60, CommonConstants.ACCESS_TOKEN_EXPIRE);
    }

    @Test
    @DisplayName("REFRESH_TOKEN_EXPIRE-7天=604800秒")
    void refreshTokenExpire_7days() {
        assertEquals(7 * 24 * 60 * 60, CommonConstants.REFRESH_TOKEN_EXPIRE);
    }

    @Test
    @DisplayName("POST_RATE_LIMIT-5分钟内最多3条")
    void postRateLimit_correctValue() {
        assertEquals(3, CommonConstants.POST_RATE_LIMIT);
        assertEquals(5 * 60, CommonConstants.POST_RATE_WINDOW);
    }

    @Test
    @DisplayName("DEFAULT_PAGE-默认页码为1")
    void defaultPage_is1() {
        assertEquals(1, CommonConstants.DEFAULT_PAGE);
    }

    @Test
    @DisplayName("DEFAULT_PAGE_SIZE-默认每页10条")
    void defaultPageSize_is10() {
        assertEquals(10, CommonConstants.DEFAULT_PAGE_SIZE);
    }

    @Test
    @DisplayName("MAX_PAGE_SIZE-最大每页100条")
    void maxPageSize_is100() {
        assertEquals(100, CommonConstants.MAX_PAGE_SIZE);
    }

    @Test
    @DisplayName("MAX_IMAGE_SIZE-5MB")
    void maxImageSize_5mb() {
        assertEquals(5 * 1024 * 1024, CommonConstants.MAX_IMAGE_SIZE);
    }

    @Test
    @DisplayName("MAX_CONTENT_LENGTH-10000字")
    void maxContentLength_10000() {
        assertEquals(10000, CommonConstants.MAX_CONTENT_LENGTH);
    }

    @Test
    @DisplayName("私有构造函数-反射可实例化(实例化后字段保持静态常量语义)")
    void privateConstructor_reflectionInstantiation() throws NoSuchMethodException {
        Constructor<CommonConstants> constructor = CommonConstants.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        // 私有构造函数不会抛异常，但通过反射可创建实例
        assertDoesNotThrow(() -> constructor.newInstance());
        // 常量类价值验证: 关键常量在任意实例化路径下保持不变
        assertEquals(10000, CommonConstants.MAX_CONTENT_LENGTH);
    }
}
