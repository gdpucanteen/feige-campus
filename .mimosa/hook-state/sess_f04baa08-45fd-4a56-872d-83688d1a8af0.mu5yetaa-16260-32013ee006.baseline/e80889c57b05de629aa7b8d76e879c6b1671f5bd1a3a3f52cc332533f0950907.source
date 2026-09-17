package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 帖子类型 — 替代旧系统的魔法数字 isSpecial == 1
 */
@Getter
@AllArgsConstructor
public enum ContentType implements IEnum<Integer> {
    NORMAL(0, "普通帖"),
    VOTE(1, "投票帖"),
    VIDEO(2, "视频帖"),
    ANONYMOUS(3, "匿名帖");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }
}
