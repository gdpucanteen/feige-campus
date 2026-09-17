package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 任务订单状态 — 替代散落的魔法数字 0/1/3/10
 *
 * 状态机合法迁移:
 *   PENDING(0)   → APPLIED(1)     [接取任务]
 *   APPLIED(1)   → FINISHED(3)    [发布者确认完成]
 *   PENDING(0)   → CANCELLED(10)  [发布者取消]
 *   APPLIED(1)   → CANCELLED(10)  [接取后取消]
 */
@Getter
@AllArgsConstructor
public enum TaskOrderState implements IEnum<Integer> {
    PENDING(0, "待接单"),
    APPLIED(1, "已接取"),
    FINISHED(3, "已完成"),
    CANCELLED(10, "已取消");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }

    public static TaskOrderState fromCode(int code) {
        for (TaskOrderState state : values()) {
            if (state.code == code) return state;
        }
        throw new IllegalArgumentException("未知的任务订单状态码: " + code);
    }

    /**
     * 判断是否可以完成
     */
    public boolean canFinish() {
        return this == APPLIED;
    }

    /**
     * 判断是否可以取消
     */
    public boolean canCancel() {
        return this == PENDING || this == APPLIED;
    }
}
