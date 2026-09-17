package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 会员实体 — 对齐原始 bbs_vip 表结构
 * vipType: 1=月卡 2=季卡 3=年卡
 * state: 0=未生效 1=生效中 2=已过期
 */
@Data
@Accessors(chain = true)
@TableName("bbs_vip")
public class Vip implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("userId")
    private String userId;

    @TableField("vipType")
    private Integer vipType;

    @TableField("startTime")
    private LocalDateTime startTime;

    @TableField("expireTime")
    private LocalDateTime expireTime;

    @TableField("state")
    private Integer state;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
