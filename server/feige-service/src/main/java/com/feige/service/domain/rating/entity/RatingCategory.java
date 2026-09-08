package com.feige.service.domain.rating.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评分分类实体 — 对齐原始 bbs_rating_category 表（R07-BUG-9体检: 原注释字符损坏已修复）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_rating_category")
public class RatingCategory implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("category_name")
    private String categoryName;

    @TableField("category_icon")
    private String categoryIcon;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField("creator_id")
    private String creatorId;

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
