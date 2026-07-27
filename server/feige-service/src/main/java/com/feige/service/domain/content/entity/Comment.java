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
 * 评论实体 ??对齐原始 bbs_comment 表结??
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

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
