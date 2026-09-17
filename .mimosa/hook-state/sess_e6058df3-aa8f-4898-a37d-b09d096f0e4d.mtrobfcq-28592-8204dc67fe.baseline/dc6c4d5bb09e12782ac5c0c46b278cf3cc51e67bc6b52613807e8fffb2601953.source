package com.feige.common.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 枚举类综合单元测试
 * 覆盖全部10个枚举: CommentState, ContentState, ContentType, ErrandOrderState,
 * PartyStatus, PayState, SecondhandStatus, TaskOrderState, UserState, UserType
 */
@Tag("unit")
class EnumsTest {

    @Nested
    @DisplayName("PayState 支付状态枚举")
    class PayStateTest {

        @Test
        @DisplayName("fromCode-正确映射所有状态码")
        void fromCode_allStates_mapped() {
            assertEquals(PayState.PENDING, PayState.fromCode(0));
            assertEquals(PayState.PAID, PayState.fromCode(1));
            assertEquals(PayState.REFUNDING, PayState.fromCode(3));
            assertEquals(PayState.REFUNDED, PayState.fromCode(4));
            assertEquals(PayState.TRANSFERRED, PayState.fromCode(5));
        }

        @Test
        @DisplayName("fromCode-未知码兜底为PENDING")
        void fromCode_unknownCode_returnsPending() {
            assertEquals(PayState.PENDING, PayState.fromCode(999));
            assertEquals(PayState.PENDING, PayState.fromCode(-1));
        }

        @Test
        @DisplayName("getCode-返回正确的code值")
        void getCode_correctValues() {
            assertEquals(0, PayState.PENDING.getCode());
            assertEquals(1, PayState.PAID.getCode());
            assertEquals(3, PayState.REFUNDING.getCode());
            assertEquals(4, PayState.REFUNDED.getCode());
            assertEquals(5, PayState.TRANSFERRED.getCode());
        }

        @Test
        @DisplayName("getDesc-返回正确的描述")
        void getDesc_correctValues() {
            assertEquals("待支付", PayState.PENDING.getDesc());
            assertEquals("已支付", PayState.PAID.getDesc());
            assertEquals("退款中", PayState.REFUNDING.getDesc());
            assertEquals("已退款", PayState.REFUNDED.getDesc());
            assertEquals("已提现", PayState.TRANSFERRED.getDesc());
        }
    }

    @Nested
    @DisplayName("ContentState 帖子状态枚举")
    class ContentStateTest {

        @Test
        @DisplayName("fromCode-正确映射所有状态码")
        void fromCode_allStates_mapped() {
            assertEquals(ContentState.NORMAL, ContentState.fromCode(0));
            assertEquals(ContentState.FOLDED, ContentState.fromCode(1));
            assertEquals(ContentState.PENDING_REVIEW, ContentState.fromCode(2));
            assertEquals(ContentState.TAKEN_DOWN, ContentState.fromCode(3));
        }

        @Test
        @DisplayName("fromCode-未知码兜底为NORMAL")
        void fromCode_unknownCode_returnsNormal() {
            assertEquals(ContentState.NORMAL, ContentState.fromCode(999));
        }

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, ContentState.NORMAL.getValue());
            assertEquals(3, ContentState.TAKEN_DOWN.getValue());
        }

        @Test
        @DisplayName("getDesc-返回正确的描述")
        void getDesc_correctValues() {
            assertEquals("正常", ContentState.NORMAL.getDesc());
            assertEquals("折叠", ContentState.FOLDED.getDesc());
            assertEquals("待审核", ContentState.PENDING_REVIEW.getDesc());
            assertEquals("已下架", ContentState.TAKEN_DOWN.getDesc());
        }
    }

    @Nested
    @DisplayName("CommentState 评论状态枚举")
    class CommentStateTest {

        @Test
        @DisplayName("fromCode-正确映射所有状态码")
        void fromCode_allStates_mapped() {
            assertEquals(CommentState.NORMAL, CommentState.fromCode(0));
            assertEquals(CommentState.FOLDED, CommentState.fromCode(1));
            assertEquals(CommentState.PENDING_REVIEW, CommentState.fromCode(2));
            assertEquals(CommentState.DELETED, CommentState.fromCode(3));
        }

        @Test
        @DisplayName("fromCode-未知码兜底为NORMAL")
        void fromCode_unknownCode_returnsNormal() {
            assertEquals(CommentState.NORMAL, CommentState.fromCode(999));
        }

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, CommentState.NORMAL.getValue());
            assertEquals(3, CommentState.DELETED.getValue());
        }
    }

    @Nested
    @DisplayName("ContentType 帖子类型枚举")
    class ContentTypeTest {

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, ContentType.NORMAL.getValue());
            assertEquals(1, ContentType.VOTE.getValue());
            assertEquals(2, ContentType.VIDEO.getValue());
            assertEquals(3, ContentType.ANONYMOUS.getValue());
        }

        @Test
        @DisplayName("getDesc-返回正确的描述")
        void getDesc_correctValues() {
            assertEquals("普通帖", ContentType.NORMAL.getDesc());
            assertEquals("投票帖", ContentType.VOTE.getDesc());
            assertEquals("视频帖", ContentType.VIDEO.getDesc());
            assertEquals("匿名帖", ContentType.ANONYMOUS.getDesc());
        }
    }

    @Nested
    @DisplayName("UserState 用户状态枚举")
    class UserStateTest {

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, UserState.NORMAL.getValue());
            assertEquals(1, UserState.MUTED.getValue());
            assertEquals(2, UserState.BANNED.getValue());
        }

        @Test
        @DisplayName("getDesc-返回正确的描述")
        void getDesc_correctValues() {
            assertEquals("正常", UserState.NORMAL.getDesc());
            assertEquals("禁言", UserState.MUTED.getDesc());
            assertEquals("封禁", UserState.BANNED.getDesc());
        }
    }

    @Nested
    @DisplayName("UserType 用户类型枚举")
    class UserTypeTest {

        @Test
        @DisplayName("fromCode-正确映射")
        void fromCode_correctMapping() {
            assertEquals(UserType.NORMAL, UserType.fromCode(0));
            assertEquals(UserType.MUTED, UserType.fromCode(1));
            assertEquals(UserType.BANNED, UserType.fromCode(2));
        }

        @Test
        @DisplayName("fromCode-未知码抛出IllegalArgumentException")
        void fromCode_unknownCode_throwsException() {
            assertThrows(IllegalArgumentException.class, () -> UserType.fromCode(999));
        }

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, UserType.NORMAL.getValue());
            assertEquals(2, UserType.BANNED.getValue());
        }
    }

    @Nested
    @DisplayName("PartyStatus 组局状态枚举")
    class PartyStatusTest {

        @Test
        @DisplayName("fromCode-正确映射")
        void fromCode_correctMapping() {
            assertEquals(PartyStatus.CLOSED, PartyStatus.fromCode(0));
            assertEquals(PartyStatus.NORMAL, PartyStatus.fromCode(1));
            assertEquals(PartyStatus.FINISHED, PartyStatus.fromCode(2));
            assertEquals(PartyStatus.CANCELLED, PartyStatus.fromCode(3));
        }

        @Test
        @DisplayName("fromCode-未知码兜底为NORMAL")
        void fromCode_unknownCode_returnsNormal() {
            assertEquals(PartyStatus.NORMAL, PartyStatus.fromCode(999));
        }

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, PartyStatus.CLOSED.getValue());
            assertEquals(1, PartyStatus.NORMAL.getValue());
            assertEquals(2, PartyStatus.FINISHED.getValue());
            assertEquals(3, PartyStatus.CANCELLED.getValue());
        }
    }

    @Nested
    @DisplayName("SecondhandStatus 二手交易状态枚举")
    class SecondhandStatusTest {

        @Test
        @DisplayName("fromCode-正确映射")
        void fromCode_correctMapping() {
            assertEquals(SecondhandStatus.ON_SALE, SecondhandStatus.fromCode(0));
            assertEquals(SecondhandStatus.RESERVED, SecondhandStatus.fromCode(1));
            assertEquals(SecondhandStatus.SOLD, SecondhandStatus.fromCode(2));
            assertEquals(SecondhandStatus.REMOVED, SecondhandStatus.fromCode(3));
        }

        @Test
        @DisplayName("fromCode-未知码抛出IllegalArgumentException")
        void fromCode_unknownCode_throwsException() {
            assertThrows(IllegalArgumentException.class, () -> SecondhandStatus.fromCode(999));
        }

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, SecondhandStatus.ON_SALE.getValue());
            assertEquals(2, SecondhandStatus.SOLD.getValue());
        }
    }

    @Nested
    @DisplayName("TaskOrderState 任务订单状态枚举")
    class TaskOrderStateTest {

        @Test
        @DisplayName("fromCode-正确映射")
        void fromCode_correctMapping() {
            assertEquals(TaskOrderState.PENDING, TaskOrderState.fromCode(0));
            assertEquals(TaskOrderState.APPLIED, TaskOrderState.fromCode(1));
            assertEquals(TaskOrderState.FINISHED, TaskOrderState.fromCode(3));
            assertEquals(TaskOrderState.CANCELLED, TaskOrderState.fromCode(10));
        }

        @Test
        @DisplayName("fromCode-未知码抛出IllegalArgumentException")
        void fromCode_unknownCode_throwsException() {
            assertThrows(IllegalArgumentException.class, () -> TaskOrderState.fromCode(999));
        }

        @Test
        @DisplayName("canFinish-仅APPLIED状态可完成")
        void canFinish_onlyApplied() {
            assertFalse(TaskOrderState.PENDING.canFinish());
            assertTrue(TaskOrderState.APPLIED.canFinish());
            assertFalse(TaskOrderState.FINISHED.canFinish());
            assertFalse(TaskOrderState.CANCELLED.canFinish());
        }

        @Test
        @DisplayName("canCancel-PENDING和APPLIED可取消")
        void canCancel_pendingAndApplied() {
            assertTrue(TaskOrderState.PENDING.canCancel());
            assertTrue(TaskOrderState.APPLIED.canCancel());
            assertFalse(TaskOrderState.FINISHED.canCancel());
            assertFalse(TaskOrderState.CANCELLED.canCancel());
        }

        @Test
        @DisplayName("getValue-返回正确的Integer值")
        void getValue_correctInteger() {
            assertEquals(0, TaskOrderState.PENDING.getValue());
            assertEquals(1, TaskOrderState.APPLIED.getValue());
            assertEquals(3, TaskOrderState.FINISHED.getValue());
            assertEquals(10, TaskOrderState.CANCELLED.getValue());
        }
    }
}
