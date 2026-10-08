package com.feige.v2.content.application;

import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * 内容挂载话题的读投影（id + 解析后的话题名），列表与详情出口共用。
 * 与端口 {@code TopicQueryPort.TopicSummary} 分离：视图只带展示必需的两列，
 * 计数/创建时间不出内容出口。
 */
public record TopicRef(PublicId id, String name) {

    public TopicRef {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
