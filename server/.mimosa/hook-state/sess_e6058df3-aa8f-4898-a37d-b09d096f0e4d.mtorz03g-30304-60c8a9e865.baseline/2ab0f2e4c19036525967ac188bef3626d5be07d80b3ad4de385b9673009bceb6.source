package com.feige.service.ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 内容审核结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModerationResult implements Serializable {

    /**
     * 审核决策
     */
    public enum Decision {
        APPROVED,     // 通过
        NEED_REVIEW,  // 需人工审核
        REJECTED      // 拒绝
    }

    private Decision decision;
    private String reason;
    private Double confidence;
    private String[] categories; // 命中的分类: politics, porn, ads, abuse, etc.

    public static ModerationResult approved() {
        return ModerationResult.builder()
            .decision(Decision.APPROVED)
            .confidence(0.99)
            .reason("内容正常")
            .build();
    }

    public static ModerationResult rejected(String reason, String... categories) {
        return ModerationResult.builder()
            .decision(Decision.REJECTED)
            .confidence(0.85)
            .reason(reason)
            .categories(categories)
            .build();
    }

    public static ModerationResult needReview(String reason, String... categories) {
        return ModerationResult.builder()
            .decision(Decision.NEED_REVIEW)
            .confidence(0.60)
            .reason(reason)
            .categories(categories)
            .build();
    }
}
