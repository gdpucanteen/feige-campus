package com.feige.v2.social.port;

import java.util.Optional;

/**
 * 本地敏感词扫描端口（R-82）：私信发送链复用内容发布链（V82）的同一词表。
 *
 * <p>形状与 content 上下文的 {@code SensitiveWordPort} 同构——本模块对内容只经 port 交互，
 * 不反向依赖 feige-content；基础设施层用同一个 {@code sensitive_word} 表适配器同时实现两侧端口。
 *
 * <p>实现方约定（与 content 链一致）：
 * <ul>
 *   <li>词表按租户隔离，只读 enabled=1 的词；逐词忽略大小写 contains 匹配；</li>
 *   <li><b>不得抛出阻断发送的异常</b>：本端口是纯本地读取，读不到词表等价于"无命中"——
 *       fail-safe 的失败方向是"少过滤"，绝不是"私信发不出来"；</li>
 *   <li>端口可选（装配不到 = 不扫）：与内容链 {@code words == null → 跳过本地扫描} 同语义，
 *       未配置本地词表的学校不因此丧失发送能力。</li>
 * </ul>
 */
public interface SensitiveWordScanPort {

    /**
     * 返回文本命中的第一个敏感词（忽略大小写的 contains 匹配）；无命中返回空。
     *
     * @param tenantId 发送者当前学校（词表按租户隔离）
     * @param text     待检文本（私信正文）
     */
    Optional<String> firstHit(long tenantId, String text);
}
