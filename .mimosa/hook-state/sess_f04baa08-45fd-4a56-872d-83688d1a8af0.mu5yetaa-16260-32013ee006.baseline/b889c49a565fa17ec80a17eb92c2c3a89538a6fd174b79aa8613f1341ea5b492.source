package com.feige.web.dto;

import jakarta.validation.constraints.NotBlank;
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
    private String contentId;

    /**
     * 悬赏类型（0=积分, 1=实物）
     */
    private int rewardKind;

    /**
     * 悬赏分配方式描述
     */
    private String rewardAllocation;

    /**
     * 悬赏数量
     */
    private Integer rewardNumber;

    /**
     * 截止时间
     */
    private LocalDateTime endTime;
}
