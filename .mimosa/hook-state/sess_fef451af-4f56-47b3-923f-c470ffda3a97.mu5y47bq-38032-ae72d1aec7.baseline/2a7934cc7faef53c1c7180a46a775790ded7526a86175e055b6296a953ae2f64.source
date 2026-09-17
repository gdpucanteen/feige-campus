package com.feige.service.domain.rating.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评分对象实体 — 对齐原始 bbs_rating_object 表（R07-BUG-9体检: 原注释字符损坏已修复）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_rating_object")
public class RatingObject implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("category_id")
    private Long categoryId;

    @TableField("object_name")
    private String objectName;

    @TableField("object_image")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String objectImage;

    @TableField("description")
    private String description;

    @TableField("average_score")
    private Double averageScore;

    @TableField("rating_count")
    private Integer ratingCount;

    @TableField("view_count")
    private Integer viewCount;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("status")
    private Integer status;

    @TableField("creator_id")
    private String creatorId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
