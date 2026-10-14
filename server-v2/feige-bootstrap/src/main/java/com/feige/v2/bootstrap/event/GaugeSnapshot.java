package com.feige.v2.bootstrap.event;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * 分组型 Gauge 的快照容器刷新（拉模式读数的公共桥接件）。
 *
 * <p>存在的理由是一处实测事故：Gauge 只能绑定强引用的瞬时值，所以拉模式读数必须先把探针结果
 * 写进容器；而**只写返回项**会让 GROUP BY 不再返回的 key 永远停在最后一次的非零读数上。
 * 2026-09-21 活进程实测——outbox 排空后 {@code feige_v2_outbox_oldest_pending_seconds} 正确回到 0，
 * 而 {@code feige_v2_outbox_pending_count} 仍报 1.0，于是"排除了没有"这件事在这条指标上永远
 * 无法被证明，告警也只能一直响。归零这一步不能省。
 *
 * <p>为什么抽出来而不是各写一遍：这条纪律现在的消费方已有三处（事件积压、人审 SLA、交易异常），
 * 而它的原始形状是"漏一句"——漏掉的那一处不会有任何症状，只会静默地永远报警。
 */
final class GaugeSnapshot {

    private GaugeSnapshot() {
    }

    /**
     * 按 key 刷新分组型 Gauge 的容器，并把这次结果里<b>没出现</b>的 key 归零。
     *
     * <p>key 刻意是泛型而不是字符串：容器是 Gauge 的身份，身份就该是它本来的类型
     * （事件类型、失败账三列组合），不该先压成一个字符串再在注册时切回来——
     * 那种"编码-解码"在某个 label 值里出现分隔符时会静默错位。
     *
     * @param live      常驻容器（Gauge 绑的是它里面的对象，不能换成新 map）
     * @param fresh     本轮探针结果；空 map 表示"这一轮什么都没有"——此时全部归零
     * @param registrar 首次见到某个 key 时注册 Gauge 并返回其容器
     */
    static <K> void apply(Map<K, AtomicLong> live, Map<K, Long> fresh,
                          Function<K, AtomicLong> registrar) {
        fresh.forEach((key, value) -> live.computeIfAbsent(key, registrar).set(value == null ? 0L : value));
        live.forEach((key, value) -> {
            if (!fresh.containsKey(key)) {
                value.set(0L);
            }
        });
    }
}
