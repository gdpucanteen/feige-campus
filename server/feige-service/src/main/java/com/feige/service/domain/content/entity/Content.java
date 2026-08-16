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
import java.util.List;

/**
 * 帖子实体 — 完全对齐原始 bbs-back-master 的 bbs_content 表结构
 * 迁移变更：Date → LocalDateTime, @ApiModel移除, Jackson注解保留
 *
 * BUG-P2-5: 话题/标签系统 — 已实现:
 *   1. Content 新增 topicTags 字段 (逗号分隔字符串, 如 "考研,实习,交友")
 *   2. 新增话题搜索 API (/v1/content/topic?tag=xxx)
 *   3. 新增热门话题 API (/v1/content/hot-topics)
 *
 * BUG-P2-21: 已新增 mediaUrls (JSON数组) + mediaType (0=无/1=图片/2=视频) 结构化媒体字段
 * BUG-P2-13: 已新增 liked/collected 瞬态字段，由 Service 层从 Redis 查询后填充
 */
@Data
@Accessors(chain = true)
@TableName("bbs_content")
public class Content implements Serializable {

    @TableId(value = "contentId", type = IdType.ASSIGN_UUID)
    private String contentId;

    @TableField("userId")
    private String userId;

    @TableField("plateId")
    private String plateId;

    @TableField("schoolId")
    private int schoolId;

    @TableField("title")
    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String title;

    @TableField("contentText")
    @NotBlank(message = "内容不能为空")
    @Size(max = 10000, message = "内容不能超过10000字")
    private String contentText;

    @TableField("contentUrl")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String contentUrl;

    /**
     * BUG-P2-21: 结构化媒体字段 — JSON 数组字符串，存储多张图片/视频URL
     * 格式: ["url1","url2","url3"]
     */
    @TableField("mediaUrls")
    private String mediaUrls;

    /**
     * BUG-P2-21: 媒体类型 (0=无/1=图片/2=视频)
     */
    @TableField("mediaType")
    private Integer mediaType;

    /**
     * BUG-P2-5: 话题标签 — 逗号分隔字符串，如 "考研,实习,交友"
     * 最多5个标签，每个标签最多20字符
     */
    @TableField("topicTags")
    @Size(max = 120, message = "话题标签总长度不能超过120字符")
    private String topicTags;

    @TableField("place")
    private String place;

    @TableField("upNum")
    private int upNum;

    @TableField("downNum")
    private int downNum;

    @TableField("commentNum")
    private int commentNum;

    @TableField("forwardNum")
    private int forwardNum;

    @TableField("realReadNum")
    private int realReadNum;

    @TableField("readNum")
    private int readNum;

    @TableField("informNum")
    private int informNum;

    @TableField("isSpecial")
    private int isSpecial;

    /**
     * P1-6: 置顶标志 (0=否, 1=置顶)
     */
    @TableField("isTop")
    private Integer isTop;

    /**
     * P3-20: 已解决标记 (0=否, 1=已解决)
     * 用于悬赏帖标记已解决，沉淀校园知识库
     */
    @TableField("isSolved")
    private Integer isSolved;

    @TableField("visibleRange")
    private int visibleRange;

    @TableField("contentState")
    private int contentState;

    @TableField("contentType")
    private int contentType;

    @TableField("noComment")
    private int noComment;

    @TableField("alumniOnly")
    private int alumniOnly;

    @TableField("haveReward")
    private int haveReward;

    @TableField("voteId")
    private String voteId;

    @TableField(exist = false)
    private List<Vote> votes;

    @TableField(exist = false)
    private List<String> schoolInfos;

    /**
     * BUG-P2-13: 当前用户是否已点赞（瞬态字段，由 Service 层从 Redis 查询后填充）
     */
    @TableField(exist = false)
    private Boolean liked;

    /**
     * BUG-P2-13: 当前用户是否已收藏（瞬态字段，由 Service 层从 Redis 查询后填充）
     */
    @TableField(exist = false)
    private Boolean collected;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
