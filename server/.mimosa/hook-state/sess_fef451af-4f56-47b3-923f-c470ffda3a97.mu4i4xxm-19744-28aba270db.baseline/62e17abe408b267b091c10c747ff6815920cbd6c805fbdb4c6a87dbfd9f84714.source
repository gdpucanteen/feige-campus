package com.feige.common.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 支付记录 DTO — 内部 API 共享
 *
 * 架构瘦身: 从 feige-api 模块迁移至 feige-common，
 * 移除微服务 Feign 客户端依赖，单体架构直接使用接口约定。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentRecordDTO implements Serializable {
    private String id;
    private String orderNum;
    private String userId;
    private BigDecimal amount;
    private String orderType;
    private Integer status;
    private String payMethod;
    private String transactionId;
}
