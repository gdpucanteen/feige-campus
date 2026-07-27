package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 报名信息实体 — 对齐原始 bbs_signupinfo 表结构
 * state: 0=已报名 1=已签到 2=已取消
 */
@Data
@Accessors(chain = true)
@TableName("bbs_signupinfo")
public class SignUpInfo implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("activityId")
    private String activityId;

    @TableField("userId")
    private String userId;

    @TableField("name")
    private String name;

    @TableField("phone")
    private String phone;

    @TableField("remark")
    private String remark;

    @TableField("state")
    private Integer state;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
