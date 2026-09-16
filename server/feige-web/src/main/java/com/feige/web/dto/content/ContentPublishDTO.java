package com.feige.web.dto.content;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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

    /**
     * 媒体承载字段 — 真实语义并非"单条链接"（V6-R2-1: 原 @Pattern("^(https?://|/).*") 会把
     * 小程序带图帖的 JSON 数组串（首字符 "["）与文字帖的空串全量拒之门外）:
     * <ul>
     *   <li>图文帖: JSON 图片数组字符串，如 ["https://oss/a.png","https://oss/b.png"]；</li>
     *   <li>视频帖: 单个视频 http(s) URL；</li>
     *   <li>文字帖: 空串或 null。</li>
     * </ul>
     * 长度上限与 bbs_content.contentUrl VARCHAR(512) 对齐；结构化校验（JSON 数组解析、
     * 逐元素 http(s) 协议白名单、单 URL 长度、图片张数 ≤6）无法用 @Pattern 表达，
     * 由 {@link ContentMediaUrlsValidator} 在 Controller 层执行 — 拦截 javascript:/data: 等危险协议的意图保留。
     */
    @Size(max = 512, message = "内容链接不能超过512字")
    private String contentUrl;
    @Size(max = 100, message = "地点不能超过100字")
    private String place;
    @Size(max = 64, message = "版块ID过长")
    private String plateId;
    /**
     * 内容类型: 0=普通/1=投票/2=匿名(树洞)/3=失物招领-丢失/4=失物招领-捡到
     * V12-2修复: 原 @Max(3) 把失物招领"捡到"(4)全量 400 拒绝（DOA）；
     * 原注释"3=转发"与失物招领语义撞车（后端无任何 3=转发 分支，PostCard 按 3=丢失渲染），已修正。
     * 后端分支仅 ==2（匿名）特判 + eq 直通过滤，3/4 天然兼容。
     */
    @Min(value = 0, message = "内容类型不合法")
    @Max(value = 4, message = "内容类型不合法")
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
