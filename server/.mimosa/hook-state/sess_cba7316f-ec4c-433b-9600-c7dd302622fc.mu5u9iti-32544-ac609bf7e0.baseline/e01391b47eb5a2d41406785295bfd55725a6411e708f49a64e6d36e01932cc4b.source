package com.feige.service.domain.ai.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * AI 聊天消息实体 — 对齐 V35 迁移 bbs_ai_chat_message 表
 * <p>
 * P0-2: 流式聊天完成后异步落库 user/assistant 两条消息（落库失败不影响聊天响应）。
 * user_id 冗余存储，与会话表双保险归属校验。
 * 无 deleted 列：消息随会话软删而不可达，本身不做逻辑删除。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_ai_chat_message")
public class AIChatMessage implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    /** 会话ID（bbs_ai_chat_session.id） */
    @TableField("session_id")
    private String sessionId;

    /** 冗余用户ID（归属校验/审计） */
    @TableField("user_id")
    private String userId;

    /** 角色: user/assistant */
    @TableField("role")
    private String role;

    /** 消息内容（user≤2000字, assistant为完整回复） */
    @TableField("content")
    private String content;

    /** token数（assistant记录当轮usage, 未知为0; user恒为0） */
    @TableField("tokens")
    private Integer tokens;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
