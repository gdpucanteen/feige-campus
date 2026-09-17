package com.feige.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 跑腿订单评价DTO — P1-1: 暴露既有 rateErrand 服务能力
 * V40: 双向评价 — 权限与状态前置（仅订单双方、订单 FINISHED、方向按评价人身份推断、每评价人每单一条）由 ErrandOrderServiceImpl.rateErrand 校验
 */
@Data
public class ErrandRateDTO {

    @NotNull(message = "评分不能为空")
    @Min(value = 1, message = "评分范围1-5星")
    @Max(value = 5, message = "评分范围1-5星")
    private Integer score;

    /** 评价标签（JSON数组字符串，如 ["速度快","态度好"]，可选） */
    @Size(max = 200, message = "标签不能超过200字")
    private String tags;

    /** 评价内容（可选） */
    @Size(max = 500, message = "评价内容不能超过500字")
    private String content;
}
