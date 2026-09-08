/**
 * 小程序 API 服务层单元测试
 * 覆盖各 API 模块的方法签名、URL 拼接、HTTP method 与参数传递
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// 统一 mock request 函数，便于断言调用参数
const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

// Mock core 模块的 request，拦截所有 API 模块的实际网络调用
vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
  BASE_URL: 'http://localhost:8082',
  ApiError: class ApiError extends Error {
    constructor(public code: number, message: string) { super(message) }
  },
}))

// Mock ./auth-di（P3-12修复: core.ts 不再动态 import auth store）
vi.mock('./auth-di', () => ({
  getAuthProvider: () => ({
    getAccessToken: () => 'test-token',
    getRefreshToken: () => 'test-refresh',
    getSchoolId: () => 1,
    setAccessToken: vi.fn(),
    setRefreshToken: vi.fn(),
    logout: vi.fn(),
  }),
  onCacheClear: () => () => { /* cleanup noop */ },
}))

// Mock @tarojs/taro（oss.ts 直接使用 Taro.uploadFile）
vi.mock('@tarojs/taro', () => ({
  default: {
    uploadFile: vi.fn(),
    request: vi.fn(),
  },
}))

// 导入被测模块（必须在 mock 之后）
import { authApi } from './auth'
import { contentApi } from './content'
import { errandApi } from './errand'
import { paymentApi } from './payment'
import type { CreatePaymentParams } from './payment'
import { walletApi } from './wallet'
import { userApi } from './user'
import { lotteryApi } from './lottery'
import { scoreApi } from './score'
import { commonApi } from './common'

describe('API 服务层', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  // ============ Auth API ============
  describe('authApi', () => {
    it('getPublicKey 应发起 GET /v1/auth/public-key', async () => {
      await authApi.getPublicKey()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auth/public-key',
      })
    })

    it('wxLogin 应发起 POST 请求并携带 code 与 schoolAppId', async () => {
      await authApi.wxLogin('wx-code-123', 'wx-appid')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auth/wx-login',
        method: 'POST',
        data: { code: 'wx-code-123', schoolAppId: 'wx-appid' },
      })
    })

    it('sendSmsCode 应携带加密手机号', async () => {
      await authApi.sendSmsCode('encrypted-phone')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auth/sms/send',
        method: 'POST',
        data: { encryptedPhone: 'encrypted-phone' },
      })
    })

    it('phoneLogin 应携带加密手机号与验证码', async () => {
      await authApi.phoneLogin('encrypted-phone', '1234')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auth/phone-login',
        method: 'POST',
        data: { encryptedPhone: 'encrypted-phone', code: '1234' },
      })
    })

    it('refresh 应携带 refreshToken', async () => {
      await authApi.refresh('rtoken')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auth/refresh',
        method: 'POST',
        data: { refreshToken: 'rtoken' },
      })
    })
  })

  // ============ Content API ============
  describe('contentApi', () => {
    it('getHome 应以 params 形式发起 GET 请求', async () => {
      await contentApi.getHome({ page: 1, pageSize: 10 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/home',
        params: { page: 1, pageSize: 10 },
      })
    })

    it('getDetail 应拼装 contentId 路径参数', async () => {
      await contentApi.getDetail('c001', 'u001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/c001',
        params: { userId: 'u001' },
      })
    })

    it('getDetail 无 userId 时不传 params', async () => {
      await contentApi.getDetail('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/c001',
        params: undefined,
      })
    })

    it('publish 应发起 POST 请求并携带 data', async () => {
      const data = { title: 't', contentText: 'c' }
      await contentApi.publish(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/publish',
        method: 'POST',
        data,
      })
    })

    it('like 应对指定 contentId 发起 POST', async () => {
      await contentApi.like('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/c001/like',
        method: 'POST',
      })
    })

    it('collect 应发起 POST 收藏请求', async () => {
      await contentApi.collect('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/c001/collect',
        method: 'POST',
      })
    })

    it('delete 应发起 DELETE 请求', async () => {
      await contentApi.delete('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/c001',
        method: 'DELETE',
      })
    })

    it('getPlates 应携带 schoolId 与 cateId', async () => {
      await contentApi.getPlates(1, 2)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/plates',
        params: { schoolId: 1, cateId: 2 },
      })
    })

    it('getPlates 默认 cateId 应为 0', async () => {
      await contentApi.getPlates(5)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/plates',
        params: { schoolId: 5, cateId: 0 },
      })
    })

    it('toggleJoinPlate 应发起 POST 加入板块请求', async () => {
      await contentApi.toggleJoinPlate('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/plates/p001/join',
        method: 'POST',
      })
    })

    it('comment 应在 data 中合并 contentId', async () => {
      await contentApi.comment('100', { text: 'hello' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/comment/publish',
        method: 'POST',
        data: { text: 'hello', contentId: '100' },
      })
    })

    it('likeComment 应对指定 commentId 发起 POST 并带 isLike=true', async () => {
      await contentApi.likeComment('cm001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/comment/cm001/like',
        method: 'POST',
        params: { isLike: true },
      })
    })
  })

  // ============ Errand API ============
  describe('errandApi', () => {
    it('publish 应发起 POST 请求', async () => {
      const data = { title: '跑腿任务', reward: 5 }
      await errandApi.publish(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/publish',
        method: 'POST',
        data,
      })
    })

    it('list 应携带分页参数发起 GET', async () => {
      await errandApi.list({ page: 1, pageSize: 20 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/list',
        params: { page: 1, pageSize: 20 },
      })
    })

    it('detail 应拼装 id 路径', async () => {
      await errandApi.detail('e001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/e001',
      })
    })

    it('accept 应发起 POST 接单请求', async () => {
      await errandApi.accept('e001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/e001/accept',
        method: 'POST',
      })
    })

    it('finish 应发起 POST 完成请求', async () => {
      await errandApi.finish('e001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/e001/finish',
        method: 'POST',
      })
    })

    it('cancel 应发起 POST 取消请求', async () => {
      await errandApi.cancel('e001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/e001/cancel',
        method: 'POST',
      })
    })

    it('appeal 应携带 reason 参数', async () => {
      await errandApi.appeal('e001', '理由')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/e001/appeal',
        method: 'POST',
        params: { reason: '理由' },
      })
    })
  })

  // ============ Payment API ============
  describe('paymentApi', () => {
    it('create 应发起 POST 统一支付请求', async () => {
      const data: CreatePaymentParams = { appId: 'wx-app', bizType: 'RECHARGE', amount: 9.9, description: '测试' }
      await paymentApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/payment/create',
        method: 'POST',
        data,
      })
    })

    it('paymentForSecondHand 应调用统一入口并携带 bizType=SECONDHAND', async () => {
      await paymentApi.paymentForSecondHand('sh001', 'wx-app')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/payment/create',
        method: 'POST',
        data: { appId: 'wx-app', bizType: 'SECONDHAND', bizId: 'sh001' },
      })
    })

    it('refund 应发起 POST 退款请求', async () => {
      await paymentApi.refund({ amount: 10, orderNum: 'ORD001' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/payment/refund',
        method: 'POST',
        data: { amount: 10, orderNum: 'ORD001' },
      })
    })

    it('queryStatus 应以 orderNum 作为查询参数并跳过缓存（BUG-2修复）', async () => {
      await paymentApi.queryStatus('ORD001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/payment/paySearchStatus',
        params: { orderNum: 'ORD001' },
        skipCache: true,
      })
    })
  })

  // ============ Wallet API ============
  describe('walletApi', () => {
    it('balance 应发起 GET 余额查询', async () => {
      await walletApi.balance()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/wallet/balance',
      })
    })

    it('withdraw 应携带 amount 与 description 作为 POST body', async () => {
      await walletApi.withdraw(100, '提现到微信')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/wallet/withdraw',
        method: 'POST',
        data: { amount: 100, description: '提现到微信' },
      })
    })

    it('withdraw 不传 description 时应为 undefined', async () => {
      await walletApi.withdraw(50)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/wallet/withdraw',
        method: 'POST',
        data: { amount: 50, description: undefined },
      })
    })

    it('records 应携带默认分页参数', async () => {
      await walletApi.records()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/wallet/records',
        params: { page: 1, pageSize: 10 },
      })
    })

    it('records 应支持自定义分页', async () => {
      await walletApi.records(3, 20)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/wallet/records',
        params: { page: 3, pageSize: 20 },
      })
    })
  })

  // ============ User API ============
  describe('userApi', () => {
    it('getMyProfile 应发起 GET /v1/user/me', async () => {
      await userApi.getMyProfile()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/me' })
    })

    it('getProfile 应拼装 userId 路径', async () => {
      await userApi.getProfile('u001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/user/profile/u001' })
    })

    it('updateProfile 应发起 PUT 请求', async () => {
      const data = { nickname: '新名字' }
      await userApi.updateProfile(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/profile',
        method: 'PUT',
        data,
      })
    })

    it('follow 应发起 POST 关注请求', async () => {
      await userApi.follow('u002')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/follow/u002',
        method: 'POST',
      })
    })

    it('unfollow 应发起 DELETE 取消关注请求', async () => {
      await userApi.unfollow('u002')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/follow/u002',
        method: 'DELETE',
      })
    })

    it('checkFollow 应发起 GET 检查关注状态', async () => {
      await userApi.checkFollow('u002')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/follow/check/u002',
      })
    })

    it('getFollowing 应携带分页参数', async () => {
      await userApi.getFollowing('u001', 2, 15)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/following/u001',
        params: { page: 2, pageSize: 15 },
      })
    })

    it('submitVerification 应发起 POST 并携带认证数据', async () => {
      const data = { stuNum: '2024001', realName: '张三', idCardUrl: 'url' }
      await userApi.submitVerification(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/verification',
        method: 'POST',
        data,
      })
    })

    it('logout 应发起 POST 登出请求', async () => {
      await userApi.logout()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/user/logout',
        method: 'POST',
      })
    })
  })

  // ============ Lottery API ============
  describe('lotteryApi', () => {
    it('create 应发起 POST 创建抽奖', async () => {
      const data = { contentId: 'c001', prizes: [{ prizeName: '一等奖', prizeCount: 1 }] }
      await lotteryApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/create',
        method: 'POST',
        data,
      })
    })

    it('participate 应以 lotteryId 作为 params', async () => {
      await lotteryApi.participate('l001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/participate',
        method: 'POST',
        params: { lotteryId: 'l001' },
      })
    })

    it('draw 应发起 POST 开奖请求', async () => {
      await lotteryApi.draw('l001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/draw',
        method: 'POST',
        params: { lotteryId: 'l001' },
      })
    })

    it('cancel 应发起 POST 取消抽奖', async () => {
      await lotteryApi.cancel('l001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/cancel',
        method: 'POST',
        params: { lotteryId: 'l001' },
      })
    })

    it('checkParticipated 应以 lotteryId 查询参与状态', async () => {
      await lotteryApi.checkParticipated('l001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/checkParticipated',
        params: { lotteryId: 'l001' },
      })
    })

    it('prizes 应查询指定抽奖的奖品列表', async () => {
      await lotteryApi.prizes('l001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/prizes',
        params: { lotteryId: 'l001' },
      })
    })

    it('detailByContent 应通过 contentId 查询抽奖详情', async () => {
      await lotteryApi.detailByContent('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/detail/byContent',
        params: { contentId: 'c001' },
      })
    })
  })

  // ============ Score API ============
  describe('scoreApi', () => {
    it('records 应以 params 发起 GET 请求', async () => {
      await scoreApi.records({ page: 1, pageSize: 10 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/score/records',
        params: { page: 1, pageSize: 10 },
      })
    })

    it('balance 应发起 GET 余额查询', async () => {
      await scoreApi.balance()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/score/balance',
      })
    })
  })

  // ============ Common API ============
  describe('commonApi', () => {
    it('globalSearch 应携带 keyword 与 schoolId', async () => {
      await commonApi.globalSearch('关键词', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/common/search',
        params: { keyword: '关键词', schoolId: 1 },
      })
    })

    it('hotContents 应携带 schoolId 与 limit', async () => {
      await commonApi.hotContents(1, 10)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/common/hot',
        params: { schoolId: 1, limit: 10 },
      })
    })

    it('unreadStats 应发起 GET 未读统计请求', async () => {
      await commonApi.unreadStats()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/common/unread-count',
      })
    })

    it('getConfig 应携带 schoolId 与 configType', async () => {
      await commonApi.getConfig(1, 'banner')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/common/config',
        params: { schoolId: 1, configType: 'banner' },
      })
    })
  })
})
