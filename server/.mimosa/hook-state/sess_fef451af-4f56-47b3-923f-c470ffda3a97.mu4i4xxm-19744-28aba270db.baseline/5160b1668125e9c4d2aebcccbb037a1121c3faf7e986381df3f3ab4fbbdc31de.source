package com.feige.common.utils;

import com.feige.common.constant.CommonConstants;

/**
 * 分页工具类 — 统一限制 page 和 pageSize 的范围
 * 防止恶意请求 pageSize=999999 导致内存溢出
 */
public final class PageUtil {

    private PageUtil() {}

    /**
     * 限制 pageSize 不超过 MAX_PAGE_SIZE (默认100)
     */
    public static int clampPageSize(int pageSize) {
        if (pageSize < 1) return CommonConstants.DEFAULT_PAGE_SIZE;
        return Math.min(pageSize, CommonConstants.MAX_PAGE_SIZE);
    }

    /**
     * 限制 page 不小于 1
     */
    public static int clampPage(int page) {
        return Math.max(page, CommonConstants.DEFAULT_PAGE);
    }
}
