package com.feige.v2.social.application;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

/**
 * WS 推送载荷（契约 {@code chat.messageRouted} 载荷子集）的序列化。
 *
 * <p>为什么在社交层手写而不用 Jackson：feige-social 不依赖 Jackson（事件出箱由
 * infrastructure 序列化），而推送信封的组装点在 {@code DirectMessageApplicationService}
 * ——交付 Receipt 的 {@code payloadText} 必须是<b>合法 JSON 对象</b>，web 层的
 * {@code V2RealtimeJson.chatPush} 才能把它嵌进 {@code {"type":"chat.message"}} 信封
 * （2026-10-08 前：投递侧传裸文本正文，chatPush readTree 失败，纯文本消息的 WS 推送
 * 永远进离线队列无限重试——E2E 修复的回归点）。
 *
 * <p>转义覆盖 JSON 强制的四类字符：引号、反斜杠、控制区（0x20 以下用短转义命名，
 * 其余按 backslash-u 加四位十六进制）；非 ASCII 原样透出（UTF-8 传输，不做反斜杠转写）。
 */
public final class RealtimePayloads {

    private RealtimePayloads() {
    }

    /** 新消息推送载荷：事件 schema 的必填五字段（messageId/conversationId/senderUserId/kind/body/sentAt）。 */
    public static String chatMessage(String messageId, String conversationId, String senderUserId,
                                     String body, Instant sentAt) {
        return "{\"messageId\":" + quote(messageId)
                + ",\"conversationId\":" + quote(conversationId)
                + ",\"senderUserId\":" + quote(senderUserId)
                + ",\"kind\":\"TEXT\""
                + ",\"body\":" + quote(body)
                + ",\"sentAt\":" + quote(DateTimeFormatter.ISO_INSTANT.format(sentAt))
                + "}";
    }

    /** 撤回替换载荷：客户端按 messageId 幂等渲染占位（线协议"替换已投递帧"口径）。 */
    public static String recall(String messageId) {
        return "{\"messageId\":" + quote(messageId)
                + ",\"kind\":\"RECALL\""
                + ",\"recalled\":true"
                + ",\"body\":\"[消息已撤回]\""
                + "}";
    }

    static String quote(String value) {
        if (value == null) {
            return "\"\"";
        }
        StringBuilder json = new StringBuilder(value.length() + 8).append('"');
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            switch (current) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (current < 0x20) {
                        // 拆开写：源码级反斜杠+u 会被 Java 预处理当成 unicode escape 直接拒绝
                        json.append('\\').append('u').append(String.format("%04x", (int) current));
                    } else {
                        json.append(current);
                    }
                }
            }
        }
        return json.append('"').toString();
    }
}
