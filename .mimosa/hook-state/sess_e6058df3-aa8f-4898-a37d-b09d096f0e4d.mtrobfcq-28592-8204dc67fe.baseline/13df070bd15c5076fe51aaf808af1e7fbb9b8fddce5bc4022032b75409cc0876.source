package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 组局状态 — 替代魔法数字
 * status: 0关闭 1正常 2已结束 3已取消
 */
@Getter
@AllArgsConstructor
public enum PartyStatus implements IEnum<Integer> {
    CLOSED(0, "关闭"),
    NORMAL(1, "正常"),
    FINISHED(2, "已结束"),
    CANCELLED(3, "已取消");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }

    public static PartyStatus fromCode(int code) {
        for (PartyStatus status : values()) {
            if (status.code == code) return status;
        }
        return NORMAL;
    }
}
