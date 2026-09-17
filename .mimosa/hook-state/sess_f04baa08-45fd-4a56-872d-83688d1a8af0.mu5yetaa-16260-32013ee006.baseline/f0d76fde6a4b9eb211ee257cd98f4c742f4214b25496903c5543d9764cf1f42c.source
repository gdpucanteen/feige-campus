package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 报名活动实体 — 对齐原始 sign_up_activity 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("sign_up_activity")
public class SignUpActivity implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("image")
    private String image;

    @TableField("content")
    private String content;

    @TableField("kind")
    private int kind;

    @TableField("state")
    private int state;

    @TableField("school_id")
    private int schoolId;

    @TableField("owner_id")
    private String ownerId;

    @TableField("alumni_only")
    private int alumniOnly;

    @TableField("link")
    private String link;

    @TableField("deposit")
    private BigDecimal deposit;

    @TableField("quota")
    private int quota;

    @TableField("current_count")
    private int currentCount;

    @TableField("deadline")
    private LocalDateTime deadline;

    @TableField("title")
    private String title;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
