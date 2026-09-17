package com.feige.service.domain.rating.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Data @Accessors(chain = true) @TableName("bbs_ratinglike")
public class RatingLike implements Serializable {
    @TableId(type = IdType.ASSIGN_UUID)
    private String id;
    @TableField("rating_id")
    private Long ratingId;
    @TableField("user_id")
    private String userId;
    /** 课程评价专属特性: is_dislike=0表示点赞, is_dislike=1表示点踩 */
    @TableField(value = "is_dislike", insertStrategy = FieldStrategy.ALWAYS)
    private Integer isDislike;
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}