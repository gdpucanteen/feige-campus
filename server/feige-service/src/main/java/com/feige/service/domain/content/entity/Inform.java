package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 举报记录实体 ??对齐原始 bbs_inform 表结??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_inform")
public class Inform implements Serializable {

    @TableId(value = "informId", type = IdType.ASSIGN_UUID)
    private String informId;

    @TableField("userId")
    private String userId;

    @TableField("schoolId")
    private int schoolId;

    @TableField("informedUserId")
    private String informedUserId;

    @TableField("contentId")
    private String contentId;

    @TableField("targetId")
    private String targetId;

    @TableField("targetText")
    private String targetText;

    @TableField("informInfo")
    private String informInfo;

    @TableField("informUrl")
    private String informUrl;

    @TableField("isContent")
    private int isContent;

    @TableField("state")
    private int state;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
