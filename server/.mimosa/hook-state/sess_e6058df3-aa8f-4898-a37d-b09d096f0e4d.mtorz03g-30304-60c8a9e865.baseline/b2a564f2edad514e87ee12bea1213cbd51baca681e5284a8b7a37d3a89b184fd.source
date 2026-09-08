package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 悬赏记录实体 ??对齐原始 bbs_reward 表结??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_reward")
public class Reward implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("content_id")
    private String contentId;

    @TableField("school_id")
    private int schoolId;

    @TableField("user_id")
    private String userId;

    @TableField("reward_state")
    private int rewardState;

    @TableField("reward_kind")
    private int rewardKind;

    @TableField("reward_allocation")
    private String rewardAllocation;

    @TableField("reward_number")
    private Integer rewardNumber;

    @TableField("answer_id")
    private String answerId;

    @TableField("end_time")
    private LocalDateTime endTime;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
