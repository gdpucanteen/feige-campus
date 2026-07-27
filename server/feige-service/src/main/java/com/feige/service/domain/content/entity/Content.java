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

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
