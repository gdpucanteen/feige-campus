/**
 * @feige/shared-types 单元测试
 * 验证类型定义、枚举值、工具函数的正确性
 */
import { describe, it, expect } from 'vitest'
import {
  getUserNickName,
  getUserAvatar,
  getUserGender,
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
  type UserVO,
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

  describe('字段兼容工具函数', () => {
    const newUser: UserVO = {
      id: 'u1',
      nickName: '小明',
      avatarUrl: 'https://example.com/a.png',
      gender: 1,
      city: '广州',
      introduction: '测试用户',
      score: 100,
      state: UserState.NORMAL,
      schoolId: 1,
      schoolName: '测试大学',
      isVip: false,
      vipExpireAt: null,
      createdAt: '2024-01-01T00:00:00Z',
    }

    const legacyUser: UserVO = {
      ...newUser,
      nickName: '',
      nickname: '旧昵称',
      avatarUrl: null as unknown as string,
      headimgUrl: 'https://example.com/old.png',
      gender: undefined as unknown as 0,
      sex: 2,
    }

    it('getUserNickName 应优先使用 nickName', () => {
      expect(getUserNickName(newUser)).toBe('小明')
    })

    it('getUserNickName 应兼容旧字段 nickname', () => {
      expect(getUserNickName(legacyUser)).toBe('旧昵称')
    })

    it('getUserNickName 在两个字段都为空时应返回空字符串', () => {
      expect(getUserNickName({ ...newUser, nickName: '', nickname: '' })).toBe('')
    })

    it('getUserAvatar 应优先使用 avatarUrl', () => {
      expect(getUserAvatar(newUser)).toBe('https://example.com/a.png')
    })

    it('getUserAvatar 应兼容旧字段 headimgUrl', () => {
      expect(getUserAvatar(legacyUser)).toBe('https://example.com/old.png')
    })

    it('getUserAvatar 在两个字段都为空时应返回 null', () => {
      expect(getUserAvatar({ ...newUser, avatarUrl: null as unknown as string, headimgUrl: undefined })).toBeNull()
    })

    it('getUserGender 应优先使用 gender', () => {
      expect(getUserGender(newUser)).toBe(1)
    })

    it('getUserGender 应兼容旧字段 sex', () => {
      expect(getUserGender(legacyUser)).toBe(2)
    })

    it('getUserGender 在字段缺失时应返回 0', () => {
      expect(getUserGender({ ...newUser, gender: 0, sex: undefined as unknown as number })).toBe(0)
    })
  })
})
