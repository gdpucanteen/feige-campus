package com.feige.web.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 悬赏创建 DTO — 白名单字段，防止 Mass Assignment 攻击
 *
 * BUG-P1-15修复: RewardController 不再直接接收 Reward 实体，
 * 改为接收 RewardCreateDTO，仅暴露允许客户端设置的字段。
 *
 * 安全原则:
 *   - userId / schoolId 由服务端从 JWT 中提取，客户端无法伪造
 *   - rewardState / createTime / updateTime / deleted 均由服务端设置
 *   - 客户端仅能指定帖子ID、悬赏类型、悬赏分配方式、悬赏数量、截止时间
 */
@Data
public class RewardCreateDTO implements Serializable {

    /**
     * 帖子ID（必填）
     */
    @NotBlank(message = "帖子ID不能为空")
    @Size(max = 64, message = "帖子ID过长")
    private String contentId;

    /**
     * 悬赏类型（0=积分, 1=实物）
     * C表#4修复: 枚举越界拒绝
     */
    @Min(value = 0, message = "悬赏类型不合法")
    @Max(value = 1, message = "悬赏类型不合法")
    private int rewardKind;

    /**
     * 悬赏分配方式描述
     * C表#16修复: 限长防打爆列
     */
    @Size(max = 200, message = "悬赏分配描述不能超过200字")
    private String rewardAllocation;

    /**
     * 悬赏数量
     * C表#4修复: 数量必须≥1且有上限 — 此前可为负数/超大，影响积分悬赏池分配
     */
    @Min(value = 1, message = "悬赏数量至少为1")
    @Max(value = 10000, message = "悬赏数量不能超过10000")
    private Integer rewardNumber;

    /**
     * 截止时间
     */
    private LocalDateTime endTime;
}
