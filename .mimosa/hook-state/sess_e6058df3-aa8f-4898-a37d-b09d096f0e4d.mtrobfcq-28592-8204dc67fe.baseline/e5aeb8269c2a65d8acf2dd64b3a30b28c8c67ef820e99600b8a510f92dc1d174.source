package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 点赞/点踩实体 — 对齐原始 bbs_admire 表结构
 * isLike: 1点赞 0取消赞 2点踩 3取消踩
 * isContent: 1帖子 0评论
 */
@Data
@Accessors(chain = true)
@TableName("bbs_admire")
public class Admire implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("userId")
    private String userId;

    @TableField("targetId")
    private String targetId;

    @TableField("isLike")
    private int isLike;

    @TableField("isContent")
    private int isContent;

    /**
     * P3-18: 表情回应类型
     * like/dislike/love/haha/wow/sad/angry
     * null 表示使用旧版 isLike 字段
     */
    @TableField("reaction_type")
    private String reactionType;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
