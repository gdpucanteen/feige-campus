package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 板块实体 ??对齐原始 bbs_plate 表结??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_plate")
public class Plate implements Serializable {

    @TableId(value = "plateId", type = IdType.ASSIGN_UUID)
    private String plateId;

    @TableField("cateId")
    private int cateId;

    @TableField("userId")
    private String userId;

    @TableField("schoolId")
    private Integer schoolId;

    @TableField("name")
    private String name;

    @TableField("introduction")
    private String introduction;

    @TableField("portraitUrl")
    private String portraitUrl;

    @TableField("backImgUrl")
    private String backImgUrl;

    @TableField("contentNum")
    private int contentNum;

    @TableField("userNum")
    private int userNum;

    @TableField("upNum")
    private int upNum;

    @TableField("downNum")
    private int downNum;

    @TableField("plateState")
    private int plateState;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;

    /**
     * 收尾修复(r02 BUG-33): 当前用户是否已关注该板块 — 非表字段，
     * 由 feige-web 的 Plate 相关 Controller 按 JWT userId 回填（对齐小程序
     * PlateGridBlock / plate-detail 的 res.joined === true 期望）。
     */
    @TableField(exist = false)
    private Boolean joined;
}
