package com.feige.common.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 跑腿订单 DTO — 内部 API 共享
 *
 * 架构瘦身: 从 feige-api 模块迁移至 feige-common，
 * 移除微服务 Feign 客户端依赖，单体架构直接使用接口约定。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ErrandOrderDTO implements Serializable {
    private String id;
    private String orderNum;
    private String userId;
    private Integer schoolId;
    private String title;
    private String description;
    private BigDecimal reward;
    private Integer status;
    private String riderId;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;
}
