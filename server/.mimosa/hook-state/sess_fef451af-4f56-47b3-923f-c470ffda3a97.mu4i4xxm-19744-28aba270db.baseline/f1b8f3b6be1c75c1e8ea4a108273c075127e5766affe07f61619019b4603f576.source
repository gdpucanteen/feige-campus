package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P2-11: 用户等级实体
 *
 * 成长值独立于积分(scores)，由发帖/评论/被赞/签到等加权累计
 * 等级头衔参考贴吧体系，校园场景精简为10级
 */
@Data
@Accessors(chain = true)
@TableName("bbs_user_level")
public class UserLevel implements Serializable {

    @TableId(value = "user_id", type = IdType.INPUT)
    private String userId;

    @TableField("growth_value")
    private Integer growthValue;

    @TableField("level")
    private Integer level;

    @TableField("total_posts")
    private Integer totalPosts;

    @TableField("total_comments")
    private Integer totalComments;

    @TableField("total_liked")
    private Integer totalLiked;

    @TableField("total_signin_days")
    private Integer totalSigninDays;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
