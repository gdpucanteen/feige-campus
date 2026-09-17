/**
 * @feige/shared-types 单元测试
 * 验证类型定义、枚举值、工具函数的正确性
 */
import { describe, it, expect } from 'vitest'
import {
  UserState,
  ContentType,
  ContentState,
  VisibleRange,
  MessageType,
  ErrandStatus,
  ErrandType,
  SecondhandStatus,
  PaymentType,
  PaymentStatus,
  PaymentChannel,
} from './index'

describe('shared-types', () => {
  describe('枚举值', () => {
    it('UserState 应有正确的枚举值', () => {
      expect(UserState.NORMAL).toBe(0)
      expect(UserState.MUTED).toBe(1)
      expect(UserState.BANNED).toBe(2)
    })

    it('ContentType 应有正确的枚举值', () => {
      expect(ContentType.NORMAL).toBe(0)
      expect(ContentType.VOTE).toBe(1)
      expect(ContentType.VIDEO).toBe(2)
      expect(ContentType.ANONYMOUS).toBe(3)
    })

    it('ContentState 应有正确的枚举值', () => {
      expect(ContentState.NORMAL).toBe(0)
      expect(ContentState.FOLDED).toBe(1)
      expect(ContentState.PENDING_REVIEW).toBe(2)
      expect(ContentState.TAKEN_DOWN).toBe(3)
    })

    it('VisibleRange 应有正确的枚举值', () => {
      expect(VisibleRange.ALL).toBe(0)
      expect(VisibleRange.SCHOOL_ONLY).toBe(1)
      expect(VisibleRange.FRIENDS_ONLY).toBe(2)
    })

    it('MessageType 应有正确的枚举值', () => {
      expect(MessageType.SYSTEM).toBe(0)
      expect(MessageType.COMMENT).toBe(1)
      expect(MessageType.LIKE).toBe(2)
      expect(MessageType.FOLLOW).toBe(3)
      expect(MessageType.ERRAND).toBe(4)
      expect(MessageType.PAYMENT).toBe(5)
    })

    it('ErrandStatus 应与 Java 端对齐', () => {
      expect(ErrandStatus.PENDING).toBe(0)
      expect(ErrandStatus.ACCEPTED).toBe(2)
      expect(ErrandStatus.FINISHED).toBe(5)
      expect(ErrandStatus.APPEALING).toBe(7)
      expect(ErrandStatus.CANCELLED).toBe(10)
    })

    it('ErrandType 应有正确的枚举值', () => {
      expect(ErrandType.DELIVERY).toBe(0)
      expect(ErrandType.PURCHASE).toBe(1)
      expect(ErrandType.OTHER).toBe(2)
    })

    it('SecondhandStatus 应有正确的枚举值', () => {
      expect(SecondhandStatus.ON_SALE).toBe(0)
      expect(SecondhandStatus.RESERVED).toBe(1)
      expect(SecondhandStatus.SOLD).toBe(2)
      expect(SecondhandStatus.REMOVED).toBe(3)
    })

    it('PaymentType 应有正确的枚举值', () => {
      expect(PaymentType.RECHARGE).toBe(0)
      expect(PaymentType.VIP).toBe(1)
      expect(PaymentType.ERRAND).toBe(2)
      expect(PaymentType.SECONDHAND).toBe(3)
      expect(PaymentType.WITHDRAW).toBe(4)
    })

    it('PaymentStatus 应有正确的枚举值', () => {
      expect(PaymentStatus.PENDING).toBe(0)
      expect(PaymentStatus.PAID).toBe(1)
      expect(PaymentStatus.FAILED).toBe(2)
      expect(PaymentStatus.REFUNDED).toBe(3)
      expect(PaymentStatus.CANCELLED).toBe(4)
    })

    it('PaymentChannel 应有正确的枚举值', () => {
      expect(PaymentChannel.WECHAT).toBe(0)
      expect(PaymentChannel.TIANQUE).toBe(1)
    })
  })

})
