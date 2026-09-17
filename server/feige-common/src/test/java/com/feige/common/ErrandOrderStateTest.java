package com.feige.common;

import com.feige.common.enums.ErrandOrderState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 跑腿订单状态枚举单元测试
 *
 * 覆盖:
 *  - fromCode 正确映射
 *  - canCancel 状态机规则
 *  - canAppeal 状态机规则
 *  - 未知 code 兜底为 PENDING
 */
@Tag("unit")
class ErrandOrderStateTest {

    // ==================== fromCode ====================

    @Test
    @DisplayName("fromCode-正确映射所有状态码")
    void fromCode_allStates_mapped() {
        assertEquals(ErrandOrderState.PENDING, ErrandOrderState.fromCode(0));
        assertEquals(ErrandOrderState.ACCEPTED, ErrandOrderState.fromCode(2));
        assertEquals(ErrandOrderState.FINISHED, ErrandOrderState.fromCode(5));
        assertEquals(ErrandOrderState.APPEALING, ErrandOrderState.fromCode(7));
        assertEquals(ErrandOrderState.CANCELLED, ErrandOrderState.fromCode(10));
    }

    @Test
    @DisplayName("fromCode-未知码抛出IllegalArgumentException")
    void fromCode_unknownCode_throwsException() {
        assertThrows(IllegalArgumentException.class, () -> ErrandOrderState.fromCode(999));
        assertThrows(IllegalArgumentException.class, () -> ErrandOrderState.fromCode(-1));
    }

    @Test
    @DisplayName("getValue-返回正确的Integer值")
    void getValue_returnsInteger() {
        assertEquals(0, ErrandOrderState.PENDING.getValue());
        assertEquals(2, ErrandOrderState.ACCEPTED.getValue());
        assertEquals(10, ErrandOrderState.CANCELLED.getValue());
    }

    // ==================== canCancel ====================

    @Test
    @DisplayName("canCancel-待接单可取消")
    void canCancel_pending_true() {
        assertTrue(ErrandOrderState.PENDING.canCancel());
    }

    @Test
    @DisplayName("canCancel-已接单可取消")
    void canCancel_accepted_true() {
        assertTrue(ErrandOrderState.ACCEPTED.canCancel());
    }

    @Test
    @DisplayName("canCancel-申诉中不可取消(V3-R1-3: 仲裁案必须走仲裁裁决)")
    void canCancel_appealing_false() {
        assertFalse(ErrandOrderState.APPEALING.canCancel());
    }

    @Test
    @DisplayName("canCancel-已完成不可取消")
    void canCancel_finished_false() {
        assertFalse(ErrandOrderState.FINISHED.canCancel());
    }

    @Test
    @DisplayName("canCancel-已取消不可再取消")
    void canCancel_cancelled_false() {
        assertFalse(ErrandOrderState.CANCELLED.canCancel());
    }

    // ==================== canAppeal ====================

    @Test
    @DisplayName("canAppeal-已接单可申诉")
    void canAppeal_accepted_true() {
        assertTrue(ErrandOrderState.ACCEPTED.canAppeal());
    }

    @Test
    @DisplayName("canAppeal-已完成可申诉")
    void canAppeal_finished_true() {
        assertTrue(ErrandOrderState.FINISHED.canAppeal());
    }

    @Test
    @DisplayName("canAppeal-待接单不可申诉")
    void canAppeal_pending_false() {
        assertFalse(ErrandOrderState.PENDING.canAppeal());
    }

    @Test
    @DisplayName("canAppeal-申诉中不可再申诉")
    void canAppeal_appealing_false() {
        assertFalse(ErrandOrderState.APPEALING.canAppeal());
    }

    @Test
    @DisplayName("canAppeal-已取消不可申诉")
    void canAppeal_cancelled_false() {
        assertFalse(ErrandOrderState.CANCELLED.canAppeal());
    }
}
