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
 * BUG-P2-5: 话题/标签系统 — 后续迭代计划:
 *   1. 新增 Topic 实体 + bbs_topic 表
 *   2. Content 新增 topicIds 字段 (JSON数组字符串, 如 "[\"topic1\",\"topic2\"]")
 *   3. 新增话题聚合页 API (/v1/content/topic/{topicId})
 *   当前版本不实现，标记为后续迭代。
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
