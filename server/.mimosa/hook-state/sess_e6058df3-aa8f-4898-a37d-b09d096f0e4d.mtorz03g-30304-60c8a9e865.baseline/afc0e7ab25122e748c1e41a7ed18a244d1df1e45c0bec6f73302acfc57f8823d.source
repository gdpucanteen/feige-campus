package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 签到打卡实体 — 对齐 bbs_sign 表
 * 补全字段: userId, signTime, consecutiveDays, rewardScore
 */
@Data @Accessors(chain = true) @TableName("bbs_sign")
public class Sign implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("sign_time")
    private LocalDateTime signTime;

    @TableField("consecutive_days")
    private Integer consecutiveDays;

    @TableField("reward_score")
    private Integer rewardScore;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
