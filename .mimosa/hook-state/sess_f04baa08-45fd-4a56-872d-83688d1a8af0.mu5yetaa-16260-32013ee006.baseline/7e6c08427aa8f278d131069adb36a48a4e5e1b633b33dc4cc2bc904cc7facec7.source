package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户评分实体 ??对齐原始 bbs_user_rating ??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_user_rating")
public class UserRating implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("object_id")
    private Long objectId;

    @TableField("user_id")
    private String userId;

    @TableField("score")
    private Double score;

    @TableField("comment")
    private String comment;

    @TableField("like_count")
    private Integer likeCount;

    @TableField("is_anonymous")
    private Integer isAnonymous;

    @TableField("image")
    private String image;

    @TableField("status")
    private Integer status;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
