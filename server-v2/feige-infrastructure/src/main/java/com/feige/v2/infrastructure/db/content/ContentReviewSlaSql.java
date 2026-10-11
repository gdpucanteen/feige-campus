package com.feige.v2.infrastructure.db.content;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.content.domain.ContentStatus;

import org.jooq.Condition;
import org.jooq.Field;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * "待人工审核"与"人审已超时"的<b>唯一</b> SQL 口径（V69 的 {@code content.review_due_at}，
 * 时刻在进入 UNDER_REVIEW 时按 {@code Content.REVIEW_SLA} = 4 小时固化、出审核态清空）。
 *
 * <p>两个消费面各自要过这个数：管理端运营概况卡片的 {@code overdueContentCount}（按租户收窄）
 * 与值班告警用的 Gauge（整表，见 {@code JooqContentReviewSlaProbe}）。各写一遍谓词时，两处会在
 * "哪些行算超时"上安静地分叉——少写一个条件、漏掉 {@code IS NOT NULL}、或拿 {@code submitted_at}
 * 顶替 {@code review_due_at}——卡片和告警互相对不上，而两边各自看都是自洽的绿。
 */
public final class ContentReviewSlaSql {

    /** 到期时刻列：{@code DATETIME(6)}，库里写的是 UTC 墙钟（换算口径同 {@code JooqAdminReadGateway}）。 */
    public static final Field<LocalDateTime> REVIEW_DUE_AT = field(name("review_due_at"), LocalDateTime.class);

    private ContentReviewSlaSql() {
    }

    /** 待人工审核 = 状态机里的 UNDER_REVIEW；取值向枚举本身要，改名不会让这里静默失配。 */
    public static Condition awaitingHumanReview() {
        return field(name("state"), String.class).eq(ContentStatus.UNDER_REVIEW.name());
    }

    /**
     * 已超时：有到期时刻（{@code IS NOT NULL}——V69 前的存量行与从未送审的行都是 NULL，
     * 没有承诺时刻就没有"超时"可言）且该时刻已过去。
     */
    public static Condition overdue(Instant now) {
        LocalDateTime nowUtc = LocalDateTime.ofInstant(
                java.util.Objects.requireNonNull(now, "now"), ZoneOffset.UTC);
        return awaitingHumanReview()
                .and(REVIEW_DUE_AT.isNotNull())
                .and(REVIEW_DUE_AT.lt(nowUtc));
    }
}
