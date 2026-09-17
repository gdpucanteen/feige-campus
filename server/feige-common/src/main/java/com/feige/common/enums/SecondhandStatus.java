package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 二手交易状态
 */
@Getter
@AllArgsConstructor
public enum SecondhandStatus implements IEnum<Integer> {
    ON_SALE(0, "在售"),
    RESERVED(1, "已预定"),
    SOLD(2, "已售出"),
    REMOVED(3, "已下架"),
    /** P2-9.1: 低信用用户发布先审后发（admin 通过后置 0 上线） */
    PENDING_REVIEW(4, "待审核");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }

    public static SecondhandStatus fromCode(int code) {
        for (SecondhandStatus s : values()) {
            if (s.code == code) return s;
        }
        throw new IllegalArgumentException("未知的二手交易状态码: " + code);
    }
}
