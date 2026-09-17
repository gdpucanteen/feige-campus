package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 热帖用户推送记录 — 审查#0-3: 去重逻辑
 * 记录每个用户已被推送过哪些热帖，避免重复推荐
 */
@Data @Accessors(chain = true) @TableName("bbs_hot_post_user")
public class HotPostUser implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("content_id")
    private String contentId;

    @TableField("push_time")
    private LocalDateTime pushTime;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
