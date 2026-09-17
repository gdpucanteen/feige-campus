package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 订阅消息发送日志实体
 * 对齐 V4 迁移脚本中的 bbs_subscription_log 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_subscription_log")
public class SubscriptionLog implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("user_id")
    private String userId;

    @TableField("template_id")
    private String templateId;

    @TableField("message_kind")
    private Integer messageKind;

    @TableField("content")
    private String content;

    @TableField("result_code")
    private Integer resultCode;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
