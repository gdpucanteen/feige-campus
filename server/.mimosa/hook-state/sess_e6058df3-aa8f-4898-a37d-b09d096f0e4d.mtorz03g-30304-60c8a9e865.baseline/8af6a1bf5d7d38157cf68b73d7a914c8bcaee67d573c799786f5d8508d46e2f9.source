package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 订阅消息计数实体 — 对齐原始 bbs_subscription_count 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_subscription_count")
public class SubscriptionCount implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private String userId;

    @TableField("template_id")
    private String templateId;

    @TableField("remaining_count")
    private Integer remainingCount;

    @TableField("is_banned")
    private Integer isBanned;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
