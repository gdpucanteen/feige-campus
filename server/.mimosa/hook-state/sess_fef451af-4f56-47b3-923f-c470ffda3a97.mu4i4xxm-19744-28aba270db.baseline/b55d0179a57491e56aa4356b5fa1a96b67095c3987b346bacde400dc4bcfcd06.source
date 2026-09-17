package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 通知/提醒实体 — 对齐原始 bbs_remind 表结构
 * type: 0赞帖子 1赞评论 2关注 3私信 4回复帖子 5回复评论 6码住 7悬赏 8跑腿 9跨校赞 10跨校评论
 * state: 0未读 1已读
 */
@Data
@Accessors(chain = true)
@TableName("bbs_remind")
public class Remind implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("userId")
    private String userId;

    @TableField("type")
    private int type;

    @TableField("state")
    private int state;

    @TableField("fromUserId")
    private String fromUserId;

    @TableField("relateId")
    private String relateId;

    @TableField(value = "readTime", fill = FieldFill.INSERT)
    private LocalDateTime readTime;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
