package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 关注关系实体 — 对齐原始 bbs_focus 表结构
 * uid: 关注者, tid: 被关注者
 */
@Data
@Accessors(chain = true)
@TableName("bbs_focus")
public class Focus implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("uid")
    private String uid;

    @TableField("tid")
    private String tid;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
