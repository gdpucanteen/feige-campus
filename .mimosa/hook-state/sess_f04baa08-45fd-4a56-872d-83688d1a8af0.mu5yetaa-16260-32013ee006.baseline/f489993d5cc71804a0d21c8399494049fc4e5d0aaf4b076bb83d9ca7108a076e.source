package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 审核记录实体 — 对齐原始 bbs_check_record 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_check_record")
public class CheckRecord implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("content_id")
    private String contentId;

    @TableField("school_id")
    private int schoolId;

    @TableField("check_state")
    private int checkState;

    @TableField("check_text")
    private String checkText;

    @TableField("break_rule_state")
    private int breakRuleState;

    @TableField("break_rule_reason")
    private String breakRuleReason;

    @TableField(value = "check_time", fill = FieldFill.INSERT)
    private LocalDateTime checkTime;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
