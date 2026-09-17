package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P3-21: 话题实体
 */
@Data
@Accessors(chain = true)
@TableName("bbs_topic")
public class Topic implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("name")
    private String name;

    @TableField("description")
    private String description;

    @TableField("icon_url")
    private String iconUrl;

    @TableField("post_count")
    private Integer postCount;

    @TableField("subscribe_count")
    private Integer subscribeCount;

    @TableField("is_official")
    private Integer isOfficial;

    @TableField("state")
    private Integer state;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
