package com.feige.v2.social.domain;

/**
 * 会话列表视角（契约 GET /dm/conversations?scope=）。
 *
 * <ul>
 *   <li>{@code INBOX}：收件箱——排除"被我隐藏的请求"；发起方始终能看到自己发出的请求会话。</li>
 *   <li>{@code REQUESTS}：陌生消息请求——我是接收方、会话仍处请求态且未隐藏。</li>
 *   <li>{@code HIDDEN}：已隐藏请求——我是接收方、请求态且被我隐藏。</li>
 * </ul>
 */
public enum ConversationListScope {
    INBOX, REQUESTS, HIDDEN;

    public static ConversationListScope parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return INBOX;
        }
        return switch (raw.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "INBOX" -> INBOX;
            case "REQUESTS" -> REQUESTS;
            case "HIDDEN" -> HIDDEN;
            default -> throw new com.feige.v2.kernel.error.V2Exception(
                    com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED, "未知会话列表视角: " + raw);
        };
    }
}
