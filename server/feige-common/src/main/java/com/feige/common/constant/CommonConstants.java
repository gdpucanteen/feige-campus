package com.feige.common.constant;

/**
 * 系统常量 — 替代旧系统散落各处的魔法数字和字符串
 */
public final class CommonConstants {

    private CommonConstants() {}

    // Redis key 前缀
    public static final String REDIS_PREFIX = "feige:";
    public static final String TOKEN_BLACKLIST_KEY = REDIS_PREFIX + "token:blacklist:";
    public static final String REFRESH_TOKEN_KEY = REDIS_PREFIX + "token:refresh:";
    public static final String RATE_LIMIT_KEY = REDIS_PREFIX + "rate:limit:";
    public static final String VERIFY_CODE_KEY = REDIS_PREFIX + "verify:code:";

    // Token 有效期
    public static final long ACCESS_TOKEN_EXPIRE = 30 * 60;          // 30分钟
    public static final long REFRESH_TOKEN_EXPIRE = 7 * 24 * 60 * 60; // 7天

    // 频率限制
    public static final int POST_RATE_LIMIT = 3;          // 5分钟内最多发帖3条
    public static final int POST_RATE_WINDOW = 5 * 60;    // 5分钟窗口
    public static final int LIKE_RATE_LIMIT = 20;          // 1分钟内最多点赞20次

    // 分页默认值
    public static final int DEFAULT_PAGE = 1;
    public static final int DEFAULT_PAGE_SIZE = 10;
    public static final int MAX_PAGE_SIZE = 100;

    // 文件上传限制
    public static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;      // 5MB

    // 帖子限制
    public static final int MAX_TITLE_LENGTH = 100;
    public static final int MAX_CONTENT_LENGTH = 10000;
}
