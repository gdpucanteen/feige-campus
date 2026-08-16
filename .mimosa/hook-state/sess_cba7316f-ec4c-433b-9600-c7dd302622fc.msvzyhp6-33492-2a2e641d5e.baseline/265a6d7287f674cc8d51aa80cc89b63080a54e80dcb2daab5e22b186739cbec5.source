package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 帖子状态 — 替代旧系统的魔法数字 contentState == 3
 */
@Getter
@AllArgsConstructor
public enum ContentState implements IEnum<Integer> {
    NORMAL(0, "正常"),
    FOLDED(1, "折叠"),
    PENDING_REVIEW(2, "待审核"),
    TAKEN_DOWN(3, "已下架");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }

    public static ContentState fromCode(int code) {
        for (ContentState state : values()) {
            if (state.code == code) return state;
        }
        return NORMAL;
    }
}
