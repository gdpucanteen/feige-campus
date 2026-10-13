package com.feige.v2.content.port;

import java.util.List;
import java.util.Optional;

/**
 * 本地敏感词库端口（V82 fail-safe 内容过滤）：发布/转发/编辑重扫前调用。
 *
 * <p>与 {@link ContentSecurityScanPort} 的关系：微信机审是"在线判定"（未配置/故障时只能降级），
 * 本端口是"本地判定"——词表在自己库里，<b>永远可执行</b>，为微信扫描不可用的窗口兜底。
 * 命中即 RISKY 留人工队列（绝不自动发布、绝不静默放行），未命中才继续走微信机审。
 *
 * <p>实现方约定：
 * <ul>
 *   <li>词表按租户隔离，只读 enabled=1 的词；</li>
 *   <li>{@link #activeWords} 允许进程内缓存（TTL 或写路径显式失效）：词表变更频次极低，
 *       短暂的跨副本陈旧只会延迟一个新词生效，不会改变"命中必留人工"的判定方向；</li>
 *   <li>{@link #firstHit} 逐词 contains 匹配（忽略大小写）：<b>规模小、发布频次低，
 *       不做 AC 自动机</b>——百词量级 × 帖子长度的一次线性扫描远低于一次微信 RTT。
 *       升级路径：词表涨到千级以上时，把实现方换成预编译的自动机（如 Ahocorasick），
 *       端口形状不变，应用服务与发布链路零感知；</li>
 *   <li>实现方不得抛出阻断发布的异常：本端口是纯本地读取，读不到词表等价于"无命中"
 *       （fail-safe 的失败方向是"少过滤"，绝不是"发不出来"——发布主链路的失败态由
 *       微信机审的 ERROR 降级语义管，见 {@link ContentSecurityScanPort}）。</li>
 * </ul>
 */
public interface SensitiveWordPort {

    /** 指定租户当前生效（enabled=1）的词表；实现方可缓存，顺序不承诺。 */
    List<String> activeWords(long tenantId);

    /**
     * 返回文本命中的第一个敏感词（忽略大小写的 contains 匹配）；无命中返回空。
     *
     * @param tenantId 作者当前学校（词表按租户隔离）
     * @param text     待检文本（标题 + 正文拼接）
     */
    Optional<String> firstHit(long tenantId, String text);

    /**
     * 失效指定租户的进程内缓存（写路径专用）。跨副本仅作用于本实例：
     * 其他副本等 TTL 到期后自然收敛，词表低频变更下可接受。
     */
    void invalidate(long tenantId);
}
