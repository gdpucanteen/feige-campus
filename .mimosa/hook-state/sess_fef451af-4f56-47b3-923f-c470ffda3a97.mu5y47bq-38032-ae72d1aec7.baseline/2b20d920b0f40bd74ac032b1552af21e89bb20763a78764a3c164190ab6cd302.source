package com.feige.web.ws;

import java.util.Map;
import java.util.Objects;

/**
 * WebSocket 消息输入校验工具 — 防复发机制 (RC-1)
 * <p>
 * 根因: 多个 Bug (#190, #191, type==null NPE, chatterId==null, receiverId==null, remindId==null)
 * 均源于「信任了客户端传入的数据，未做 null/blank/大小校验」。
 * <p>
 * 防复发策略: 所有 WebSocket Handler 的 {@code handleTextMessage} 方法
 * 必须通过此工具类校验输入后再处理业务逻辑，确保：
 * <ul>
 *   <li>type 字段非 null 非空（防止 switch NPE）</li>
 *   <li>关键业务参数（receiverId/chatterId/messageId 等）非 null 非空</li>
 *   <li>消息内容大小在允许范围内</li>
 * </ul>
 * <p>
 * 使用示例:
 * <pre>{@code
 * String type = WsInputValidator.requireType(payload);  // null 时抛 WsValidationException
 * String receiverId = WsInputValidator.requireField(payload, "receiverId");
 * WsInputValidator.requireNonBlank(content, "content");
 * }</pre>
 */
public final class WsInputValidator {

    private WsInputValidator() {}

    /**
     * 校验并提取 type 字段 — 防止 switch(type) NPE
     *
     * @param payload WebSocket 消息 payload
     * @return type 值
     * @throws WsValidationException 如果 type 为 null 或空
     */
    public static String requireType(Map<String, Object> payload) {
        Object rawType = payload.get("type");
        if (!(rawType instanceof String type) || type.isBlank()) {
            throw new WsValidationException("消息缺少type字段或type为空");
        }
        return type;
    }

    /**
     * 校验并提取必填字段
     *
     * @param payload  WebSocket 消息 payload
     * @param fieldName 字段名
     * @return 字段值
     * @throws WsValidationException 如果字段为 null 或空
     */
    public static String requireField(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value == null) {
            throw new WsValidationException("缺少必填字段: " + fieldName);
        }
        String str = value.toString();
        if (str.isBlank()) {
            throw new WsValidationException("字段不能为空: " + fieldName);
        }
        return str;
    }

    /**
     * 校验字符串非 null 非 blank
     */
    public static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new WsValidationException("字段不能为空: " + fieldName);
        }
        return value;
    }

    /**
     * 校验消息内容长度
     *
     * @param content    消息内容
     * @param maxLength  最大允许长度
     * @throws WsValidationException 如果内容超长
     */
    public static void requireContentLength(String content, int maxLength) {
        if (content != null && content.length() > maxLength) {
            throw new WsValidationException("消息内容不能超过" + maxLength + "字");
        }
    }

    /**
     * 校验 payload 非空
     */
    public static void requirePayload(Map<String, Object> payload) {
        Objects.requireNonNull(payload, "消息payload不能为null");
        if (payload.isEmpty()) {
            throw new WsValidationException("消息payload不能为空");
        }
    }

    /**
     * WebSocket 校验异常 — 区分于业务异常，Handler 捕获后返回 error 消息给客户端
     */
    public static class WsValidationException extends RuntimeException {
        public WsValidationException(String message) {
            super(message);
        }
    }
}
