package com.feige.web.dto.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.regex.Pattern;

/**
 * V6-R2-1: contentUrl 结构化校验器。
 *
 * <p>contentUrl 的真实语义是媒体承载字段（对齐小程序发布页 pages/publish/index.vue 的载荷构造）：
 * <ul>
 *   <li>图文帖: JSON 图片数组字符串，如 ["https://oss/a.png","https://oss/b.png"]（首字符 "["）；</li>
 *   <li>视频帖: 单个视频 http(s) URL；</li>
 *   <li>文字帖: 空串或 null。</li>
 * </ul>
 *
 * <p>原 @Pattern("^(https?://|/).*") 无法表达该复合语义，导致带图帖/文字帖发布全量 400；
 * 且 Bean Validation 注解也无法约束"数组元素数/逐元素协议白名单/单元素长度"，
 * 故本类以代码实现结构化校验，替代原 @Pattern（拦截 javascript:/data: 等危险协议经
 * 客户端渲染的意图保留）。整体长度上限由 DTO 上的 @Size(max=512) 与
 * bbs_content.contentUrl VARCHAR(512) 对齐。
 */
public final class ContentMediaUrlsValidator {

    /** 图片张数上限（对齐小程序发布页 9 宫格内的常用上限，防超长载荷绕过） */
    public static final int MAX_URLS = 6;
    /** 单个 URL 长度上限（对齐 bbs_content.contentUrl 列宽的一半，留多图余量） */
    public static final int MAX_URL_LENGTH = 512;
    /** 仅允许 http(s) 绝对地址 — 拦截 javascript:/data:/相对路径等注入面 */
    private static final Pattern URL_PATTERN = Pattern.compile("^https?://\\S+$");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ContentMediaUrlsValidator() {
    }

    /**
     * 校验 contentUrl 是否符合媒体承载语义。
     *
     * @param contentUrl 客户端提交的 contentUrl 原文
     * @return null 表示校验通过；非 null 为可直接透出给客户端的违规原因
     */
    public static String validate(String contentUrl) {
        // 文字帖: 空串/null 放行（Bean Validation 对空串执行整串匹配是原 P0 缺陷的成因之一）
        if (contentUrl == null || contentUrl.isBlank()) {
            return null;
        }
        String trimmed = contentUrl.trim();
        List<String> urls;
        if (trimmed.startsWith("[")) {
            // 图文帖: JSON 字符串数组
            List<String> parsed;
            try {
                parsed = MAPPER.readValue(trimmed, new TypeReference<List<String>>() {});
            } catch (Exception e) {
                return "内容链接不是合法的 JSON 字符串数组";
            }
            if (parsed.size() > MAX_URLS) {
                return "图片最多" + MAX_URLS + "张";
            }
            urls = parsed;
        } else {
            // 视频帖: 单个视频 URL（也兼容历史单链接帖）
            urls = List.of(trimmed);
        }
        for (String url : urls) {
            if (url == null || !URL_PATTERN.matcher(url).matches()) {
                return "链接必须以 http(s):// 开头";
            }
            if (url.length() > MAX_URL_LENGTH) {
                return "单个链接不能超过" + MAX_URL_LENGTH + "字";
            }
        }
        return null;
    }
}
