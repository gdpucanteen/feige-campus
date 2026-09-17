package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P2-12: 用户勋章关系实体
 */
@Data
@Accessors(chain = true)
@TableName("bbs_user_badge")
public class UserBadge implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("badge_id")
    private String badgeId;

    @TableField("awarded_time")
    private LocalDateTime awardedTime;

    @TableField("awarded_by")
    private String awardedBy;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
