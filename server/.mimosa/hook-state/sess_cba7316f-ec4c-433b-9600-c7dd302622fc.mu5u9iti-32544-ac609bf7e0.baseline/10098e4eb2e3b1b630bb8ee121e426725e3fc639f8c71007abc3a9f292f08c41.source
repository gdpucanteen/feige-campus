package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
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
    @Size(max = 500, message = "图片地址不能超过500字")
    private String orderImg;
    @Size(max = 100, message = "起点地址不能超过100字")
    private String orderStartPlace;
    @Size(max = 100, message = "终点地址不能超过100字")
    private String orderEndPlace;
    @Size(max = 500, message = "备注不能超过500字")
    private String orderRemark;
    /** C表#2修复: 订单金额必须大于0且精度受控（此前可0/负/超大精度，影响结算口径） */
    @DecimalMin(value = "0.01", message = "订单金额必须大于0")
    @Digits(integer = 8, fraction = 2, message = "订单金额格式不合法(整数最多8位,小数最多2位)")
    private BigDecimal orderCost;
    private LocalDateTime orderDeadline;
    @Size(max = 100, message = "专业信息不能超过100字")
    private String applicantMajor;
    @Size(max = 100, message = "学历信息不能超过100字")
    private String applicantQualification;
}
