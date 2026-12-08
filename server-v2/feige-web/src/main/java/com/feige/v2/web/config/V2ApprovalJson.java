package com.feige.v2.web.config;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 审批决定与执行回执使用 MVC 的同一份 JSON 配置。 */
@Component
public final class V2ApprovalJson {
    private final JsonMapper mapper;

    public V2ApprovalJson(JsonMapper mapper) {
        this.mapper = java.util.Objects.requireNonNull(mapper);
    }

    public String write(Object value) {
        return mapper.writeValueAsString(value);
    }

    public <T> T read(String value, Class<T> type) {
        return mapper.readValue(value, type);
    }
}
