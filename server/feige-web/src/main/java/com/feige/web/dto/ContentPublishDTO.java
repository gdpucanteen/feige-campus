package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 帖子发布DTO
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
}
