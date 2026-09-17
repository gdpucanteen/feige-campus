package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 评论状态 — 替代魔法数字
 * state: 0正常 1折叠 2待审核 3已删除
 */
@Getter
@AllArgsConstructor
public enum CommentState implements IEnum<Integer> {
    NORMAL(0, "正常"),
    FOLDED(1, "折叠"),
    PENDING_REVIEW(2, "待审核"),
    DELETED(3, "已删除");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }

    public static CommentState fromCode(int code) {
        for (CommentState state : values()) {
            if (state.code == code) return state;
        }
        return NORMAL;
    }
}
