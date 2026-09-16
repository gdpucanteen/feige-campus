/**
 * Admin 后台 API 模块单元测试
 * 覆盖: modules.ts 中各 API 模块的方法签名、URL 拼装、HTTP method 与参数传递
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

// 统一 mock request 函数
const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
  setToken: vi.fn(),
  getToken: vi.fn(() => null),
  ApiError: class ApiError extends Error {
    constructor(public code: number, message: string) { super(message) }
  },
}))

// 导入被测模块
import { authApi, adminApi, contentApi, commentApi, plateApi, errandApi,
 lotteryApi, ratingApi, rewardApi, walletApi,
 secondhandApi, secondhandChatApi } from './modules'

describe('Admin API 模块', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  // ============ Auth API ============
  describe('authApi', () => {
    it('getPublicKey 应发起 GET 请求', async () => {
      await authApi.getPublicKey()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/auth/public-key' })
    })

    it('adminLogin 应发起 POST 并携带用户名与加密密码', async () => {
      await authApi.adminLogin('admin', 'encrypted-pwd')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auth/admin/login',
        method: 'POST',
        data: { username: 'admin', encryptedPassword: 'encrypted-pwd' },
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

    // E1修复: 登出接口接线 — 服务端吊销 token
    it('logout 应发起 POST /v1/auth/logout', async () => {
      await authApi.logout()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/auth/logout', method: 'POST' })
    })
  })

  // ============ Admin API ============
  describe('adminApi', () => {
    it('getDashboardStats 应携带日期参数', async () => {
      await adminApi.getDashboardStats({ startDate: '2024-01-01', endDate: '2024-01-31' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/dashboard/stats',
        params: { startDate: '2024-01-01', endDate: '2024-01-31' },
      })
    })

    it('getDashboardTrend 默认 7 天', async () => {
      await adminApi.getDashboardTrend()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/dashboard/trend',
        params: { days: 7 },
      })
    })

    it('getUsers 应携带分页参数', async () => {
      await adminApi.getUsers({ page: 1, pageSize: 20, keyword: 'test' })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/users')
      expect((call.params as Record<string, unknown>).page).toBe(1)
      expect((call.params as Record<string, unknown>).keyword).toBe('test')
    })

    it('updateUserState 应发起 PUT 请求', async () => {
      await adminApi.updateUserState('u001', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/users/u001/state',
        method: 'PUT',
        params: { state: 1 },
      })
    })

    it('foldContent 应发起 POST 并携带 reason', async () => {
      await adminApi.foldContent('c001', '违规内容')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/contents/c001/fold',
        method: 'POST',
        params: { reason: '违规内容' },
      })
    })

    it('getSystemMonitor 应发起 GET 请求', async () => {
      await adminApi.getSystemMonitor()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/monitor' })
    })

    // T6.4: 学生认证审核 API 测试
    it('getVerifications 应携带分页与状态参数', async () => {
      await adminApi.getVerifications({ page: 1, pageSize: 20, state: 0 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/certification/list')
      expect((call.params as Record<string, unknown>).page).toBe(1)
      expect((call.params as Record<string, unknown>).state).toBe(0)
    })

    it('approveVerification 应发起 POST 请求', async () => {
      await adminApi.approveVerification('v001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/certification/v001/approve',
        method: 'POST',
      })
    })

    it('rejectVerification 应发起 POST 并携带驳回原因', async () => {
      await adminApi.rejectVerification('v001', '材料不齐')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/certification/v001/reject',
        method: 'POST',
        params: { reason: '材料不齐' },
      })
    })
  })

  // ============ Content API ============
  describe('contentApi', () => {
    it('publish 应发起 POST', async () => {
      const data = { title: 't' }
      await contentApi.publish(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/publish',
        method: 'POST',
        data,
      })
    })


    it('delete 应发起 DELETE', async () => {
      await contentApi.delete('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/contents/c001',
        method: 'DELETE',
      })
    })


  })

  // ============ Comment API ============
  describe('commentApi', () => {
    it('publish 应发起 POST', async () => {
      const data = { text: 'comment', contentId: 'c001' }
      await commentApi.publish(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/comment/publish',
        method: 'POST',
        data,
      })
    })



    it('delete 应发起 DELETE', async () => {
      await commentApi.delete('cm001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/comment/cm001',
        method: 'DELETE',
      })
    })
  })

  // ============ Plate API ============
  describe('plateApi', () => {
    it('create 应发起 POST', async () => {
      const data = { name: '板块1' }
      await plateApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/plate/create',
        method: 'POST',
        data,
      })
    })

    it('list 应发起 GET', async () => {
      await plateApi.list()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/plate/list' })
    })

    it('update 应发起 PUT', async () => {
      const data = { name: '新名称' }
      await plateApi.update('p001', data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/plate/p001',
        method: 'PUT',
        data,
      })
    })

    it('delete 应发起 DELETE', async () => {
      await plateApi.delete('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/plate/p001',
        method: 'DELETE',
      })
    })
  })

  // ============ Errand API ============
  describe('errandApi', () => {
    it('publish 应发起 POST', async () => {
      const data = { title: '跑腿' }
      await errandApi.publish(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/errand/publish',
        method: 'POST',
        data,
      })
    })

    it('detail 应拼装 id 路径', async () => {
      await errandApi.detail('e001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/errand/e001' })
    })

  })

  // ============ Payment API ============

  // ============ Lottery API ============
  describe('lotteryApi', () => {
    it('create 应发起 POST', async () => {
      const data = { title: '抽奖' }
      await lotteryApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/lottery/create',
        method: 'POST',
        data,
      })
    })


  })

  // ============ Rating API ============
  describe('ratingApi', () => {
    it('categoryList 应携带 schoolId', async () => {
      await ratingApi.categoryList(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rating/category/list',
        params: { schoolId: 1 },
      })
    })


  })

  // ============ Reward API ============
  describe('rewardApi', () => {
    it('create 应发起 POST', async () => {
      const data = { contentId: 'c001', amount: 10 }
      await rewardApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/reward/create',
        method: 'POST',
        data,
      })
    })


  })

  // ============ Wallet API ============
  describe('walletApi', () => {


    it('records 应支持 targetUserId 参数', async () => {
      await walletApi.records(1, 20, 'u001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/wallet/records',
        params: { page: 1, pageSize: 20, targetUserId: 'u001' },
      })
    })

  })

  // ============ Search API ============

  // ============ Secondhand API ============
  describe('secondhandApi', () => {
    it('detail 应拼装 admin id 路径', async () => {
      await secondhandApi.detail('sh001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/secondhand/sh001' })
    })

    it('updateStatus 应发起 PUT', async () => {
      await secondhandApi.updateStatus('sh001', 2)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/secondhand/sh001/status',
        method: 'PUT',
        params: { status: 2 },
      })
    })

  })

  // ============ Secondhand Chat API ============
  describe('secondhandChatApi', () => {
    it('list 无 chaterId 时不传 params', async () => {
      await secondhandChatApi.list()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/list',
        params: undefined,
      })
    })

    it('list 有 chaterId 时应携带', async () => {
      await secondhandChatApi.list('ch001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/secondhand-chat/list',
        params: { chaterId: 'ch001' },
      })
    })

    it('unread 应发起 GET', async () => {
      await secondhandChatApi.unread()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/secondhand-chat/unread' })
    })
  })
})
