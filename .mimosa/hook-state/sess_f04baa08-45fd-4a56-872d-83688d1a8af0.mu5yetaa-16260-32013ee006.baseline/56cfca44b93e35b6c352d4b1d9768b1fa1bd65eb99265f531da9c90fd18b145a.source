package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 任务订单创建DTO
 * S5修复: 防止Mass Assignment，敏感字段(orderId/orderState/publisherId/schoolId)由服务端赋值
 */
@Data
public class TaskOrderCreateDTO {
    @NotBlank(message = "订单内容不能为空")
    @Size(max = 1000, message = "内容不能超过1000字")
    private String orderContent;

    private Integer orderKind;
    private String orderImg;
    private String orderStartPlace;
    private String orderEndPlace;
    private String orderRemark;
    private BigDecimal orderCost;
    private LocalDateTime orderDeadline;
    private String applicantMajor;
    private String applicantQualification;
}
