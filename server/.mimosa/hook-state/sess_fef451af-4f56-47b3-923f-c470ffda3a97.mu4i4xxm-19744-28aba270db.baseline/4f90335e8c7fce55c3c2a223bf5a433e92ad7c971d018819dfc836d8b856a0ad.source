package com.feige.common.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 内容帖子 DTO — 内部 API 共享
 *
 * 架构瘦身: 从 feige-api 模块迁移至 feige-common，
 * 移除微服务 Feign 客户端依赖，单体架构直接使用接口约定。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContentDTO implements Serializable {
    private String id;
    private String userId;
    private String title;
    private String content;
    private String plateId;
    private Integer schoolId;
    private Integer status;
    private Integer viewCount;
    private Integer likeCount;
    private Integer commentCount;
    private LocalDateTime createdAt;
}
