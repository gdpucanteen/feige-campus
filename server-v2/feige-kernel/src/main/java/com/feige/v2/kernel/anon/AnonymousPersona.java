package com.feige.v2.kernel.anon;

import java.util.Objects;

/**
 * 匿名身份（persona）值对象：别名昵称 + 预设头像 key。
 *
 * <p>匿名内容对外展示的三元组 = {@code authorPseudonymId}（既有，稳定别名 ID）+
 * {@code alias}（随机昵称）+ {@code avatarKey}（预设头像）。昵称与头像由服务端确定性派生，
 * 客户端不可自选（防冒充）；同帖同人恒定，跨帖重随机。
 *
 * @param alias     展示昵称，非空、长度由词池上限约束（≤48 字符）
 * @param avatarKey 预设头像 key，必须在 {@link AnonymousPersonaCatalog#isKnownAvatar(String)} 内
 */
public record AnonymousPersona(String alias, String avatarKey) {

    public AnonymousPersona {
        Objects.requireNonNull(alias, "alias");
        Objects.requireNonNull(avatarKey, "avatarKey");
        if (alias.isBlank() || alias.length() > 48) {
            throw new IllegalArgumentException("匿名昵称必须为 1..48 字符");
        }
        if (!AnonymousPersonaCatalog.isKnownAvatar(avatarKey)) {
            throw new IllegalArgumentException("未知匿名头像 key: " + avatarKey);
        }
    }
}
