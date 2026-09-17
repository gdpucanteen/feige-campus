package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 信息卡片实体 — 对齐原始 bbs_info_card 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_info_card")
public class InfoCard implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    @TableField("kind")
    private Integer kind;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("content")
    private String content;

    @TableField("image_url")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String imageUrl;

    @TableField("mini_app_id")
    private String miniAppId;

    @TableField("mini_app_path")
    private String miniAppPath;

    @TableField("web_url")
    private String webUrl;

    @TableField("title")
    private String title;

    @TableField("show_position")
    private String showPosition;

    @TableField("is_show")
    private Integer isShow;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
