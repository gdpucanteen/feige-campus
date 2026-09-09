package com.feige.web.dto.content;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 帖子发布DTO
 * BUG-P3-2: 从 feige-web/dto/ 提取到 feige-web/dto/content/ 子目录
 * S5修复: 防止Mass Assignment，敏感字段(userId/contentId/upNum等)由服务端赋值
 *
 * C表#8/#9修复: 枚举型 int 补白名单边界、URL/自由文本补长度与协议约束 —
 * 防越界值入库（越权可见性语义）与任意协议 URL（javascript: 等）经客户端渲染
 */
@Data
public class ContentPublishDTO {
    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String title;

    @NotBlank(message = "内容不能为空")
    @Size(max = 10000, message = "内容不能超过10000字")
    private String contentText;

    /** 仅允许 http(s) 与站内相对路径，拦截 javascript:/data: 等危险协议 */
    @Size(max = 500, message = "内容链接不能超过500字")
    @Pattern(regexp = "^(https?://|/).*", message = "链接必须以 http(s):// 或 / 开头")
    private String contentUrl;
    @Size(max = 100, message = "地点不能超过100字")
    private String place;
    @Size(max = 64, message = "版块ID过长")
    private String plateId;
    /** 内容类型: 0=普通/2=匿名(树洞)/3=转发 */
    @Min(value = 0, message = "内容类型不合法")
    @Max(value = 3, message = "内容类型不合法")
    private Integer contentType;
    /** 可见范围: 0=公开/1=校友/2=仅自己 — 越界值语义未定义，直接拒绝 */
    @Min(value = 0, message = "可见范围不合法")
    @Max(value = 2, message = "可见范围不合法")
    private Integer visibleRange;
    @Min(value = 0, message = "禁止评论标记不合法")
    @Max(value = 1, message = "禁止评论标记不合法")
    private Integer noComment;
    @Min(value = 0, message = "校友可见标记不合法")
    @Max(value = 1, message = "校友可见标记不合法")
    private Integer alumniOnly;
    @Min(value = 0, message = "悬赏标记不合法")
    @Max(value = 1, message = "悬赏标记不合法")
    private Integer haveReward;
    @Size(max = 64, message = "投票ID过长")
    private String voteId;

    /**
     * BUG-P2-21: 结构化媒体URLs — JSON数组字符串
     * 格式: ["url1","url2","url3"]
     */
    @Size(max = 2000, message = "媒体地址过长")
    private String mediaUrls;

    /**
     * BUG-P2-21: 媒体类型 (0=无/1=图片/2=视频)
     */
    @Min(value = 0, message = "媒体类型不合法")
    @Max(value = 2, message = "媒体类型不合法")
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
