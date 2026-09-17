package com.feige.web.dto.content;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V6-R2-1: contentUrl 结构化校验器测试 —
 * 覆盖真实发布语义的全部路径: 文字帖空串 / 1~6 图 JSON / 超 6 图拒绝 /
 * 非法协议 URL 拒绝 / 纯视频帖单 URL / 坏 JSON / 单 URL 超长。
 */
@DisplayName("contentUrl 结构化校验器(V6-R2-1)")
class ContentMediaUrlsValidatorTest {

    private static String jsonOf(String... urls) {
        return "[" + java.util.Arrays.stream(urls)
                .map(u -> "\"" + u + "\"")
                .collect(Collectors.joining(",")) + "]";
    }

    @Test
    @DisplayName("文字帖: null 与空串放行")
    void textPost_emptyPasses() {
        assertNull(ContentMediaUrlsValidator.validate(null));
        assertNull(ContentMediaUrlsValidator.validate(""));
        assertNull(ContentMediaUrlsValidator.validate("   "));
    }

    @Test
    @DisplayName("图文帖: 1 图与 6 图 JSON 数组放行")
    void imagePost_jsonArrayPasses() {
        assertNull(ContentMediaUrlsValidator.validate(
                jsonOf("https://oss.example.com/a.png")));
        assertNull(ContentMediaUrlsValidator.validate(
                jsonOf("https://oss.example.com/1.png", "https://oss.example.com/2.png",
                        "https://oss.example.com/3.png", "https://oss.example.com/4.png",
                        "https://oss.example.com/5.png", "https://oss.example.com/6.png")));
    }

    @Test
    @DisplayName("图文帖: 超 6 图拒绝")
    void imagePost_moreThanSixRejected() {
        String violation = ContentMediaUrlsValidator.validate(
                jsonOf("https://oss.example.com/1.png", "https://oss.example.com/2.png",
                        "https://oss.example.com/3.png", "https://oss.example.com/4.png",
                        "https://oss.example.com/5.png", "https://oss.example.com/6.png",
                        "https://oss.example.com/7.png"));
        assertNotNull(violation);
        assertTrue(violation.contains("最多6张"), "实际: " + violation);
    }

    @Test
    @DisplayName("纯视频帖: 单个 http(s) URL 放行")
    void videoPost_singleUrlPasses() {
        assertNull(ContentMediaUrlsValidator.validate("https://oss.example.com/video/a.mp4"));
        assertNull(ContentMediaUrlsValidator.validate("http://oss.example.com/video/a.mp4"));
    }

    @Test
    @DisplayName("危险协议拒绝: javascript:/data:/相对路径（数组元素与单 URL 均拦）")
    void dangerousProtocolsRejected() {
        assertNotNull(ContentMediaUrlsValidator.validate("javascript:alert(1)"));
        assertNotNull(ContentMediaUrlsValidator.validate("data:text/html;base64,xxx"));
        assertNotNull(ContentMediaUrlsValidator.validate(
                jsonOf("https://oss.example.com/a.png", "javascript:alert(1)")));
        // 语义收紧: 媒体元素必须是可渲染的绝对 http(s) 地址，不再放行站内相对路径
        assertNotNull(ContentMediaUrlsValidator.validate("/static/a.png"));
        assertNotNull(ContentMediaUrlsValidator.validate("ftp://oss.example.com/a.png"));
    }

    @Test
    @DisplayName("坏 JSON / 非字符串元素拒绝")
    void malformedJsonRejected() {
        assertNotNull(ContentMediaUrlsValidator.validate("[not-json"));
        assertNotNull(ContentMediaUrlsValidator.validate("{\"url\":\"https://a.png\"}"), "对象不是数组");
    }

    @Test
    @DisplayName("单 URL 超长拒绝，恰好 512 放行")
    void oversizedUrlRejected() {
        String tail = "a".repeat(512 - "https://oss.example.com/".length());
        assertNull(ContentMediaUrlsValidator.validate("https://oss.example.com/" + tail));
        assertNotNull(ContentMediaUrlsValidator.validate("https://oss.example.com/" + tail + "x"));
    }
}
