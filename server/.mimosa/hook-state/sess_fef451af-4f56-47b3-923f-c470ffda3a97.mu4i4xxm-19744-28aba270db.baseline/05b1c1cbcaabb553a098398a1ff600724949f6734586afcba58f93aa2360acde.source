package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 校友认证实体 — 对齐原始 bbs_userschool 表结构
 * state: 0=待审核 1=已通过 2=已拒绝
 */
@Data
@Accessors(chain = true)
@TableName("bbs_userschool")
public class UserSchool implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("userId")
    private String userId;

    @TableField("schoolId")
    private Integer schoolId;

    @TableField("stuNum")
    private String stuNum;

    @TableField("realName")
    private String realName;

    @TableField("idCardUrl")
    @JsonIgnore
    private String idCardUrl;

    @TableField("state")
    private Integer state;

    @TableField("rejectReason")
    private String rejectReason;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
