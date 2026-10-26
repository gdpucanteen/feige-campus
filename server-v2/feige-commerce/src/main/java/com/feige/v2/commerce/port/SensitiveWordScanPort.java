package com.feige.v2.commerce.port;

import java.util.Optional;

/**
 * 本地敏感词扫描端口（commerce 侧，P0-1 评价 comment 用）。
 *
 * <p>形状与 social/content 上下文的同名端口同构——这是仓库既定的模块边界口径：
 * 每个域定义自己的端口，基础设施层用同一张 {@code sensitive_word} 表适配，bootstrap 完成接线。
 *
 * <p>实现方约定（fail-safe 方向 = 少过滤，绝不是"功能发不出来"）：
 * <ul>
 *   <li>词表按租户隔离，只读 enabled=1 的词；逐词忽略大小写 contains 匹配；</li>
 *   <li><b>不得抛出阻断业务的异常</b>：读不到词表等价于"无命中"；</li>
 *   <li>端口可选（装配不到 = 不扫）：未配置本地词表的学校不因此丧失评价能力。</li>
 * </ul>
 */
public interface SensitiveWordScanPort {

    /**
     * 返回文本命中的第一个敏感词（忽略大小写的 contains 匹配）；无命中返回空。
     *
     * @param tenantId 评价人当前学校（词表按租户隔离）
     * @param text     待检文本（评价 comment）
     */
    Optional<String> firstHit(long tenantId, String text);
}
