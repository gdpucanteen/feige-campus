package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评论实体 — 对齐原始 bbs_comment 表结构
 *
 * BUG-P2-6: 多级评论支持 — 实体已有 replyCommentId 字段，可支持多级嵌套回复。
 * 当前前端仅展示两级（主评论 + 子评论），后续迭代可适配楼中楼展示。
 * 数据层无需改动，仅需前端适配多级 replyCommentId 递归渲染。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_comment")
public class Comment implements Serializable {

    @TableId(value = "commentId", type = IdType.ASSIGN_UUID)
    private String commentId;

    @TableField("userId")
    private String userId;

    @TableField("contentId")
    @NotBlank(message = "帖子ID不能为空")
    private String contentId;

    @TableField("replyCommentId")
    private String replyCommentId;

    @TableField("isReply")
    private int isReply;

    @TableField("replyNickName")
    private String replyNickName;

    @TableField("replyUserId")
    private String replyUserId;

    @TableField("isMain")
    private int isMain;

    @TableField("commentText")
    @NotBlank(message = "评论内容不能为空")
    @Size(max = 500, message = "评论内容不能超过500字")
    private String commentText;

    @TableField("commentUrl")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String commentUrl;

    @TableField("childrenNum")
    private int childrenNum;

    @TableField("upNum")
    private int upNum;

    @TableField("downNum")
    private int downNum;

    @TableField("informNum")
    private int informNum;

    @TableField("commentState")
    private int commentState;

    /** 当前查看者是否已点赞，仅用于接口响应，不落库。 */
    @TableField(exist = false)
    private Boolean liked;

    /** 审计P1修复(楼中楼): 子评论数瞬态出口——前端按 childCount 渲染"查看全部回复"，
     *  此前该字段恒缺导致楼中楼入口永不出现（childrenNum 仅存在于实体层不对外暴露）。 */
    @TableField(exist = false)
    private Integer childCount;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
