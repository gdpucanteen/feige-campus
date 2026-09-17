package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum UserState implements IEnum<Integer> {
    NORMAL(0, "正常"),
    MUTED(1, "禁言"),
    BANNED(2, "封禁");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }
}
