package com.feige.service.domain.ai.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * AI 聊天会话实体 — 对齐 V35 迁移 bbs_ai_chat_session 表
 * <p>
 * P0-2: AI 聊天会话持久化。此前消息仅前端内存态，退出页面即丢失。
 * deleted 字段命中 MyBatis-Plus 全局逻辑删除配置（logic-delete-field: deleted），
 * 查询自动过滤、removeById 自动软删。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_ai_chat_session")
public class AIChatSession implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private String id;

    /** 所属用户ID（归属校验唯一依据，越权访问返回403） */
    @TableField("user_id")
    private String userId;

    /** 会话标题（默认"新对话"，首条消息后取前20字自动生成） */
    @TableField("title")
    private String title;

    /** 学校ID（创建时取自JWT，0=未知） */
    @TableField("school_id")
    private Integer schoolId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /** 最近活跃时间（会话列表排序键，每轮对话落库后刷新） */
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除: 0=正常 1=已删除 */
    @TableField("deleted")
    private Integer deleted;
}
