package com.feige.v2.social.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

/**
 * 申诉聚合 restore 往返：持久化参数重建后裁决事实不得丢失（2026-11-19 修复的回归锁）。
 *
 * <p>真实缺陷：15 参构造器从未给 {@code decidedBy/decidedAt/decisionReason} 赋值——
 * {@code decide()} 的内存态修改掩盖了它，任何从 DB 的 restore（列表/详情/重启后读回）
 * 都会静默丢失裁决事实：作者侧"我的申诉"看不到裁决时间与结论（staging 实测）。
 */
class AppealRestoreRoundTripTest {

    @Test
    void restorePreservesDecidedFacts() {
        Instant now = Instant.parse("2026-11-19T18:19:39Z");
        Instant decidedAt = now.plusSeconds(3600);
        PublicId decider = PublicId.random();
        Appeal appeal = Appeal.open(PublicId.random(), 101L, Appeal.TargetType.CONTENT, PublicId.random(),
                PublicId.random(), "HIDDEN", "内容没有违规", now);
        appeal.decide(true, decider, "申诉成立，恢复展示", decidedAt);

        // 模拟仓储落库后重读：jOOQ 层按行值逐参 restore（列映射已核验齐全）。
        Appeal restored = Appeal.restore(appeal.id(), 101L, Appeal.TargetType.CONTENT, appeal.targetId(),
                appeal.appellantId(), appeal.originalState(), appeal.reason(), appeal.status(),
                appeal.decidedBy().orElse(null), appeal.decidedAt().orElse(null),
                appeal.decisionReason().orElse(null), appeal.dueAt(), appeal.createdAt(),
                appeal.updatedAt(), appeal.version());

        assertThat(restored.status()).isEqualTo(Appeal.Status.UPHELD);
        assertThat(restored.decidedAt()).as("restore 后裁决时间不得丢失")
                .contains(decidedAt);
        assertThat(restored.decidedBy()).as("restore 后裁决人不得丢失")
                .contains(decider);
        assertThat(restored.decisionReason()).as("restore 后裁决理由不得丢失")
                .contains("申诉成立，恢复展示");
    }
}
