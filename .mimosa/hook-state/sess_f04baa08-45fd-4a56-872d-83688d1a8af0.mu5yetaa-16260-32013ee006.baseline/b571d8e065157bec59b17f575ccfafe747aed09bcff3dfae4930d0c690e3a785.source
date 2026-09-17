package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 用户类型/状态 — 替代魔法数字
 * state: 0正常 1禁言 2封禁
 */
@Getter
@AllArgsConstructor
public enum UserType implements IEnum<Integer> {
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

    public static UserType fromCode(int code) {
        for (UserType type : values()) {
            if (type.code == code) return type;
        }
        throw new IllegalArgumentException("未知的用户类型码: " + code);
    }
}
