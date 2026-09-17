package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 登录记录实体 — 对齐 bbs_loginrecord 表
 * loginType: 1=微信 2=手机号 3=管理员
 *
 * 修复: 列名从 camelCase 改为 snake_case，与其他实体保持一致
 * （map-underscore-to-camel-case=true 已启用，无需显式 @TableField）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_loginrecord")
public class LoginRecord implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("login_ip")
    private String loginIp;

    @TableField("login_type")
    private Integer loginType;

    @TableField("device_info")
    private String deviceInfo;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
