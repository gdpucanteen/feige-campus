package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 热帖库实体 — 审查#0-3: 恢复热帖推荐去重逻辑
 * 管理员从优质帖子中筛选放入热帖库
 */
@Data @Accessors(chain = true) @TableName("bbs_hot_post_library")
public class HotPostLibrary implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("content_id")
    private String contentId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("weight")
    private Integer weight; // 权重(用于优先推荐)

    @TableField("is_active")
    private Integer isActive;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
