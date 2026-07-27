package com.feige.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 跑腿订单 DTO — 跨服务共享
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
    private Integer status; // 0=待接单, 1=已接单, 2=已完成, 3=已取消
    private String riderId;
    private LocalDateTime createdAt;
    private LocalDateTime completedAt;
}
