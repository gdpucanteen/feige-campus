package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 学校实体 — 对齐原始 bbs_school 表结构
 */
@Data
@Accessors(chain = true)
@TableName("bbs_school")
public class School implements Serializable {

    @TableId(value = "schoolId", type = IdType.AUTO)
    private Integer schoolId;

    @TableField("schoolName")
    private String schoolName;

    @TableField("appId")
    private String appId;

    /** SVC-037: 微信小程序 appSecret，从 School 表查询而非全局配置 */
    @TableField("appSecret")
    private String appSecret;

    @TableField("schoolLogo")
    private String schoolLogo;

    @TableField("state")
    private int state;

    @TableField("createTime")
    private LocalDateTime createTime;
}
