package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 活动主办方实体 — 对齐原始 bbs_activityowner 表结构
 * ownerType: 1=个人 2=社团 3=官方
 * state: 0=待审核 1=已通过 2=已拒绝
 */
@Data
@Accessors(chain = true)
@TableName("bbs_activityowner")
public class ActivityOwner implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("userId")
    private String userId;

    @TableField("ownerName")
    private String ownerName;

    @TableField("ownerType")
    private Integer ownerType;

    @TableField("contactInfo")
    private String contactInfo;

    @TableField("schoolId")
    private Integer schoolId;

    @TableField("state")
    private Integer state;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
