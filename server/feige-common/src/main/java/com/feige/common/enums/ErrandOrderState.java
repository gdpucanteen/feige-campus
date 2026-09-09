package com.feige.common.enums;

import com.baomidou.mybatisplus.annotation.IEnum;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 跑腿订单状态 — 替代散落的魔法数字 0/1/2/5/7/10
 *
 * 状态机合法迁移:
 *   PENDING(0)  → PAID(1)       [支付成功]
 *   PAID(1)    → ACCEPTED(2)    [骑手接单]
 *   ACCEPTED(2) → FINISHED(5)    [发布者确认完成]
 *   ACCEPTED(2) → APPEALING(7)   [发起申诉]
 *   FINISHED(5) → APPEALING(7)   [完成后申诉]
 *   PENDING(0)  → CANCELLED(10)  [发布者取消]
 *   PAID(1)    → CANCELLED(10)  [支付后取消]
 *   ACCEPTED(2) → CANCELLED(10)  [接单后取消]
 *   APPEALING(7)→ CANCELLED(10) [仲裁裁决退款（仅 arbitrateErrand，V3-R1-3: 用户不可取消）]
 *   APPEALING(7)→ FINISHED(5)   [仲裁裁决继续履行（仅 arbitrateErrand）]
 *   PAID(1)    → EXCEPTION(99)  [SEC-M02: 履约补偿异常状态]
 */
@Getter
@AllArgsConstructor
public enum ErrandOrderState implements IEnum<Integer> {
    PENDING(0, "待支付"),
    PAID(1, "已支付"),
    ACCEPTED(2, "已接单"),
    FINISHED(5, "已完成"),
    APPEALING(7, "申诉中"),
    CANCELLED(10, "已取消"),
    EXCEPTION(99, "异常");

    @JsonValue
    private final int code;
    private final String desc;

    @Override
    public Integer getValue() {
        return code;
    }

    public static ErrandOrderState fromCode(int code) {
        for (ErrandOrderState state : values()) {
            if (state.code == code) return state;
        }
        // 修复 Bug-M2: 无效状态码不再静默返回 PENDING，抛出异常防止错误状态机判断
        throw new IllegalArgumentException("未知的跑腿订单状态码: " + code);
    }

    /**
     * 判断是否可以取消（用户侧取消）
     * V3-R1-3修复: APPEALING(申诉中) 不可取消 — 申诉案必须走仲裁裁决
     * （arbitrateErrand 7→5 结算骑手 / 7→10 退款取消），不允许取消动作绕过/销毁仲裁
     */
    public boolean canCancel() {
        return this == PENDING || this == PAID || this == ACCEPTED;
    }

    /**
     * 判断是否可以申诉
     */
    public boolean canAppeal() {
        return this == ACCEPTED || this == FINISHED;
    }
}
