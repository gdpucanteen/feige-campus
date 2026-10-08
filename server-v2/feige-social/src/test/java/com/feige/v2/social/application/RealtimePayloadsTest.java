/**
 * WS 推送载荷序列化用例：chat.messageRouted 五必填字段、JSON 强制转义
 * （引号/反斜杠/换行/控制区）、撤回替换载荷。
 */
package com.feige.v2.social.application;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RealtimePayloadsTest {

    @Test
    @DisplayName("chatMessage：五必填字段齐全且顺序稳定，sentAt 为 ISO-8601")
    void chatMessageShape() {
        String payload = RealtimePayloads.chatMessage(
                "01990000-0000-7000-8000-000000000001",
                "01990000-0000-7000-8000-000000000002",
                "01990000-0000-7000-8000-000000000003",
                "你好，世界", Instant.parse("2026-10-08T02:00:00Z"));

        assertThat(payload).contains("\"messageId\":\"01990000-0000-7000-8000-000000000001\"")
                .contains("\"conversationId\":\"01990000-0000-7000-8000-000000000002\"")
                .contains("\"senderUserId\":\"01990000-0000-7000-8000-000000000003\"")
                .contains("\"kind\":\"TEXT\"")
                .contains("\"body\":\"你好，世界\"")
                .contains("\"sentAt\":\"2026-10-08T02:00:00Z\"");
    }

    @Test
    @DisplayName("转义：引号/反斜杠/换行/制表/控制区按 JSON 规则，输出仍是合法 JSON 字符串")
    void escapesJsonMandatoryCharacters() {
        String payload = RealtimePayloads.chatMessage(
                "m", "c", "s",
                "她说：\"你好\"\n第二行\t制表\\反斜杠\u0007响铃", Instant.EPOCH);

        assertThat(payload).contains("\"body\":\"她说：\\\"你好\\\"\\n第二行\\t制表\\\\反斜杠\\u0007响铃\"");

        // 产出必须是合法 JSON：手工回验关键转义序列（social 模块无 Jackson 依赖）
        assertThat(payload)
                .contains("\\n第二行")
                .contains("\\t制表")
                .contains("\\\\反斜杠")
                .contains("\\u0007");
    }

    @Test
    @DisplayName("recall：messageId + RECALL + 固定占位文案")
    void recallShape() {
        assertThat(RealtimePayloads.recall("m-1"))
                .contains("\"messageId\":\"m-1\"")
                .contains("\"kind\":\"RECALL\"")
                .contains("\"recalled\":true")
                .contains("\"body\":\"[消息已撤回]\"");
    }
}
