package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P2-12: 勋章定义实体
 */
@Data
@Accessors(chain = true)
@TableName("bbs_badge")
public class Badge implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("name")
    private String name;

    @TableField("description")
    private String description;

    @TableField("icon_url")
    private String iconUrl;

    @TableField("category")
    private String category;

    @TableField("condition_type")
    private String conditionType;

    @TableField("condition_value")
    private Integer conditionValue;

    @TableField("state")
    private Integer state;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
