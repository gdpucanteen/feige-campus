package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 评论点赞记录实体 — DIMC-01 修复（audit-findings/dim-consistency.md A-2/C-1）
 *
 * <p>评论点赞的事实源落库，对齐 {@link LikeRecord}（bbs_like_record）模式：
 * Redis Set {@code feige:comment:like:{commentId}} 降级为可丢失的加速层，
 * 键过期/丢失后由本表回源（读路径）与幂等防重（写路径 uk_comment_like_comment_user）。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_comment_like")
public class CommentLike implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    /** 评论ID（bbs_comment.commentId） */
    @TableField("comment_id")
    private String commentId;

    /** 点赞用户ID */
    @TableField("user_id")
    private String userId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
