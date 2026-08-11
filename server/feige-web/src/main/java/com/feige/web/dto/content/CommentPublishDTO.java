package com.feige.web.dto.content;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 评论发布DTO
 * BUG-P3-2: 从 feige-web/dto/ 提取到 feige-web/dto/content/ 子目录
 * S5修复: 防止Mass Assignment，敏感字段(userId/commentId/upNum/downNum/commentState等)由服务端赋值
 */
@Data
public class CommentPublishDTO {
    @NotBlank(message = "内容ID不能为空")
    private String contentId;

    @NotBlank(message = "评论内容不能为空")
    @Size(max = 2000, message = "评论内容不能超过2000字")
    private String commentText;

    private String commentUrl;
    private String replyCommentId;
    private Integer isReply;
    private String replyNickName;
    private String replyUserId;
    private Integer isMain;
}
