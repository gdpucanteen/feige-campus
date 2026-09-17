package com.feige.web.dto.content;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 评论发布DTO
 * BUG-P3-2: 从 feige-web/dto/ 提取到 feige-web/dto/content/ 子目录
 * S5修复: 防止Mass Assignment，敏感字段(userId/commentId/upNum/downNum/commentState等)由服务端赋值
 *
 * C表#12修复: 回复昵称（社工面）等自由文本限长、枚举标记补 0/1 边界
 */
@Data
public class CommentPublishDTO {
    @NotBlank(message = "内容ID不能为空")
    @Size(max = 64, message = "内容ID过长")
    private String contentId;

    @NotBlank(message = "评论内容不能为空")
    @Size(max = 2000, message = "评论内容不能超过2000字")
    private String commentText;

    @Size(max = 500, message = "评论图片地址不能超过500字")
    private String commentUrl;
    @Size(max = 64, message = "回复评论ID过长")
    private String replyCommentId;
    @Min(value = 0, message = "回复标记不合法")
    @Max(value = 1, message = "回复标记不合法")
    private Integer isReply;
    @Size(max = 50, message = "回复昵称不能超过50字")
    private String replyNickName;
    @Size(max = 64, message = "回复用户ID过长")
    private String replyUserId;
    @Min(value = 0, message = "主评标记不合法")
    @Max(value = 1, message = "主评标记不合法")
    private Integer isMain;
}
