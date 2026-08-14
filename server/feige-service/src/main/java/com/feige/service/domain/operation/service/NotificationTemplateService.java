package com.feige.service.domain.operation.service;

import java.util.Map;

/**
 * AA2: 通知模板服务 — 模板化通知内容生成
 *
 * 设计:
 * 1. 通知类型与模板映射
 * 2. 占位符替换
 * 3. 支持多语言（后续扩展）
 */
public final class NotificationTemplateService {

    private NotificationTemplateService() {}

    // 通知类型常量
    public static final int TYPE_LIKE = 1;
    public static final int TYPE_COMMENT = 2;
    public static final int TYPE_FOLLOW = 3;
    public static final int TYPE_SYSTEM = 4;
    public static final int TYPE_COLLECT = 5;
    public static final int TYPE_REPLY = 6;
    public static final int TYPE_MENTION = 7;

    // 通知模板
    private static final Map<Integer, String> TEMPLATES = Map.of(
            TYPE_LIKE, "{sender} 赞了你的帖子「{title}」",
            TYPE_COMMENT, "{sender} 评论了你的帖子「{title}」: {content}",
            TYPE_FOLLOW, "{sender} 关注了你",
            TYPE_SYSTEM, "{content}",
            TYPE_COLLECT, "{sender} 收藏了你的帖子「{title}」",
            TYPE_REPLY, "{sender} 回复了你的评论: {content}",
            TYPE_MENTION, "{sender} 在帖子「{title}」中提到了你"
    );

    // 通知图标
    private static final Map<Integer, String> ICONS = Map.of(
            TYPE_LIKE, "❤️",
            TYPE_COMMENT, "💬",
            TYPE_FOLLOW, "👥",
            TYPE_SYSTEM, "📢",
            TYPE_COLLECT, "🔖",
            TYPE_REPLY, "💬",
            TYPE_MENTION, "@"
    );

    /**
     * 生成通知文本
     */
    public static String render(int type, Map<String, String> params) {
        String template = TEMPLATES.get(type);
        if (template == null) {
            return params.getOrDefault("content", "");
        }
        String result = template;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }

    /**
     * 获取通知类型图标
     */
    public static String getIcon(int type) {
        return ICONS.getOrDefault(type, "🔔");
    }

    /**
     * 获取通知类型名称
     */
    public static String getTypeName(int type) {
        return switch (type) {
            case TYPE_LIKE -> "点赞";
            case TYPE_COMMENT -> "评论";
            case TYPE_FOLLOW -> "关注";
            case TYPE_SYSTEM -> "系统通知";
            case TYPE_COLLECT -> "收藏";
            case TYPE_REPLY -> "回复";
            case TYPE_MENTION -> "提及";
            default -> "通知";
        };
    }
}
