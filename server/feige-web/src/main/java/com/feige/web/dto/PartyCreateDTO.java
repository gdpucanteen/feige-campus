package com.feige.web.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 组局创建DTO
 * S5修复: 防止Mass Assignment，敏感字段(id/schoolId/userId/numJoin/status)由服务端赋值
 */
@Data
public class PartyCreateDTO {
    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题不能超过100字")
    private String title;

    private Integer kindId;
    @Size(max = 2000, message = "详情不能超过2000字")
    private String detail;
    private LocalDateTime time;
    private String address;
    private String lat;
    private String lng;
    private Integer sexId;
    private String sexType;
    @NotNull(message = "价格不能为空")
    @DecimalMin(value = "0.0", message = "价格不能为负")
    private BigDecimal price;
    private String payType;
    private String images;
    private Integer manNum;
    private Integer womanNum;
    private Integer num;
}
