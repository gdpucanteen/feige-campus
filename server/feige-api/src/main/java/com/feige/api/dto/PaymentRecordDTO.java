package com.feige.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 支付记录 DTO — 跨服务共享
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
    private String orderType;    // errand=跑腿, clockin=打卡, vip=会员
    private Integer status;      // 0=待支付, 1=已支付, 2=已退款, 3=已取消
    private String payMethod;    // wechat=微信, balance=余额
    private String transactionId;
}
