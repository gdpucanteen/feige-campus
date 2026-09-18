package com.feige.v2.content.domain;

import java.util.Objects;

/**
 * 媒体引用：只保存媒体上下文签发的稳定 ID 与规格，不保存可访问 URL。
 *
 * <p>URL 必须是短时效签名结果，由 {@code MediaAccessPort} 在访问判定之后签发；
 * 把 URL 写进内容表会让旧链接绕过策略与删除事实。
 */
public record MediaRef(PublicMediaId mediaId, Kind kind, long sizeBytes, Integer durationSeconds) {

    public enum Kind {
        IMAGE, VIDEO, AUDIO, FILE
    }

    public MediaRef {
        Objects.requireNonNull(mediaId, "mediaId");
        Objects.requireNonNull(kind, "kind");
        if (sizeBytes <= 0) {
            throw new IllegalArgumentException("媒体大小必须为正数");
        }
        if ((kind == Kind.VIDEO || kind == Kind.AUDIO) && (durationSeconds == null || durationSeconds <= 0)) {
            throw new IllegalArgumentException("音视频媒体必须声明时长");
        }
    }

    /** 媒体上下文的公开 ID 与内容 ID 同一套规则，避免自增主键外泄。 */
    public record PublicMediaId(String value) {
        public PublicMediaId {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("媒体 ID 不能为空");
            }
        }
    }
}
