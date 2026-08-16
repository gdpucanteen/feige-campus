package com.feige.web.dto.content;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 帖子发布DTO
 * BUG-P3-2: 从 feige-web/dto/ 提取到 feige-web/dto/content/ 子目录
 * S5修复: 防止Mass Assignment，敏感字段(userId/contentId/upNum等)由服务端赋值
 */
@Data
public class ContentPublishDTO {
    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String title;

    @NotBlank(message = "内容不能为空")
    @Size(max = 10000, message = "内容不能超过10000字")
    private String contentText;

    private String contentUrl;
    private String place;
    private String plateId;
    private Integer contentType;
    private Integer visibleRange;
    private Integer noComment;
    private Integer alumniOnly;
    private Integer haveReward;
    private String voteId;

    /**
     * BUG-P2-21: 结构化媒体URLs — JSON数组字符串
     * 格式: ["url1","url2","url3"]
     */
    private String mediaUrls;

    /**
     * BUG-P2-21: 媒体类型 (0=无/1=图片/2=视频)
     */
    private Integer mediaType;

    /**
     * BUG-P2-5: 话题标签 — 逗号分隔字符串，如 "考研,实习,交友"
     * 最多5个标签，每个标签最多20字符
     */
    @Size(max = 120, message = "话题标签总长度不能超过120字符")
    private String topicTags;

    /**
     * P2-14: 匿名/树洞模式 — true=匿名发布(contentType=2), false=普通帖
     */
    private Boolean isAnonymous;
}
