package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 广告实体 — 对齐原始 bbs_adv 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_adv")
public class Advertisement implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("kind")
    private int kind;

    @TableField("adv_state")
    private int advState;

    @TableField("show_position")
    private String showPosition;

    @TableField("image_urls")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String imageUrls;

    @TableField("title")
    private String title;

    @TableField("content")
    private String content;

    @TableField("school_id")
    private int schoolId;

    @TableField("adv_order")
    private int advOrder;

    @TableField("is_show")
    private int isShow;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
