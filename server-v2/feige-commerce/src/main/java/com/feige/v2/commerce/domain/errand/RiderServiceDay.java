package com.feige.v2.commerce.domain.errand;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 骑手"当日接单量"的日窗口：{@code [from, to)} 半开区间，正好对应
 * {@code ErrandOrderRepository.countAcceptedBetween(tenantId, riderId, from, to)}。
 *
 * <h2>为什么日界取 UTC（这就是当前口径下的"学校本地日"）</h2>
 * 配额要按"学校本地的一天"计，这一点没有争议；有争议的是<b>哪一天算一天</b>，而 V2 目前
 * <b>没有任何学校时区事实</b>：{@code school} 表只有 id/code/name/status/策略列，没有 timezone 列，
 * {@code ActiveTenant} 也不带时区。于是只剩两个选择：
 * <ol>
 *   <li>在交付层或应用层写死 "Asia/Shanghai"——多数学校确实在东八区，但这是把<b>猜</b>写成事实：
 *       一旦有境外校区，配额会在当地时间的错误时刻重置，而审计里看不出来；</li>
 *   <li>沿用系统里<b>已经存在</b>的那条时间轴口径：骑手可服务时段 {@code active_from/active_to}
 *       在 {@code JooqRiderEligibility.withinServiceWindow} 里就是按 UTC 把 {@code Instant} 截成
 *       {@code LocalTime} 判定的，交易域所有时刻也一律以 UTC 落库（{@code CommerceValues.utc}）。</li>
 * </ol>
 * 本类取第 2 条：<b>配额日窗口与可服务时段窗口必须在同一条时间轴上</b>，否则同一天会出现两个
 * "今天"——时段判定说还在 08:00 服务窗内，配额却已经翻篇重置，骑手可以用"跨日"把每日上限刷穿。
 *
 * <p>要改成真正的分校本地日，必须先给 {@code school} 补 timezone 列（迁移 + 实体 + 装配），
 * 然后把本类与 {@code withinServiceWindow} <b>一起</b>换成该时区。只换一处比不换更糟。
 *
 * <p>类型存在的意义就是"只有一个地方定义今天"。{@code RiderApplicationService#acceptedToday}
 * 原先自己手算了一份同样的 UTC 日窗口（写路径与"我能不能接单"的读路径各算各的，只要有一处改了日界，
 * 页面与接单就会给出两个答案）——<b>P3-31 已收口</b>：读路径改为调用 {@link #containing(Instant)}，
 * 全仓只剩本类一处定义日界。若将来要换成分校本地日，改本类一处即可（前提是先给 {@code school}
 * 补 timezone 列）。
 */
public record RiderServiceDay(Instant from, Instant to) {

    public RiderServiceDay {
        from = Objects.requireNonNull(from, "from");
        to = Objects.requireNonNull(to, "to");
        if (!to.isAfter(from)) {
            throw ErrorCode.VALIDATION_FAILED.of("日窗口结束必须晚于开始: " + from + " ~ " + to);
        }
    }

    /** 给定时刻所在的整日窗口（UTC 零点起、次日零点止）。 */
    public static RiderServiceDay containing(Instant at) {
        Objects.requireNonNull(at, "at");
        Instant startOfDay = at.atOffset(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
        return new RiderServiceDay(startOfDay, startOfDay.plus(Duration.ofDays(1)));
    }
}
