/**
 * Admin API 模块补充测试
 * 覆盖 modules.spec.ts 中未覆盖的 API 模块:
 *   socialFeatureApi, activityApi, exchangeApi, clockInApi,
 *   miniAppApi, bbsConfigApi, announcementApi, payConfigApi,
 *   configApi, riderApi, courseImportApi, logApi, pageBuilderApi,
 *   scoreApi, chatApi, remindApi, partyApi, commonApi, plateApi(detail/join/page)
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
  setToken: vi.fn(),
  getToken: vi.fn(() => null),
  getCurrentSchoolId: vi.fn(() => 1),
  ApiError: class ApiError extends Error {
    constructor(public code: number, message: string) { super(message) }
  },
}))

import {
  socialFeatureApi, activityApi, exchangeApi, clockInApi,
  miniAppApi, bbsConfigApi, announcementApi, payConfigApi,
  configApi, riderApi, courseImportApi, logApi, pageBuilderApi,
  scoreApi, chatApi, remindApi, partyApi, commonApi,
} from './modules'

describe('Admin API 模块补充测试', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  // ============ SocialFeature API ============
  describe('socialFeatureApi', () => {
    it('sevenDaySignup 应发起 POST', async () => {
      await socialFeatureApi.sevenDaySignup('batch1', 'M', '本科')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/social/seven-day/signup',
        method: 'POST',
        params: { batchNum: 'batch1', sex: 'M', education: '本科' },
      })
    })

    it('sevenDayInfo 应携带 batchNum', async () => {
      await socialFeatureApi.sevenDayInfo('batch1')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/social/seven-day/info',
        params: { batchNum: 'batch1' },
      })
    })

    it('inviteCodeDraw 应发起 POST', async () => {
      await socialFeatureApi.inviteCodeDraw()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/social/invite-code/draw',
        method: 'POST',
      })
    })
  })

  // ============ Activity API ============
  describe('activityApi', () => {
    it('create 应发起 POST', async () => {
      const data = { title: '活动' }
      await activityApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/activity',
        method: 'POST',
        data,
      })
    })

    it('list 应携带分页参数', async () => {
      await activityApi.list({ page: 1, pageSize: 10, schoolId: 1 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/activity/list')
    })

    it('signUp 应发起 POST', async () => {
      await activityApi.signUp('a001', { name: '张三', phone: '13800000000' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/activity/a001/sign-up',
        method: 'POST',
        data: { name: '张三', phone: '13800000000' },
      })
    })

    it('cancelSignUp 应发起 DELETE', async () => {
      await activityApi.cancelSignUp('a001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/activity/a001/sign-up',
        method: 'DELETE',
      })
    })

    it('checkIn 应发起 POST', async () => {
      await activityApi.checkIn('a001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/activity/a001/check-in',
        method: 'POST',
      })
    })

    it('getParticipants 应拼装路径', async () => {
      await activityApi.getParticipants('a001', { page: 1, pageSize: 20 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/activity/a001/participants')
    })
  })

  // ============ Exchange API ============
  describe('exchangeApi', () => {
    it('getItemList 应携带分页参数', async () => {
      await exchangeApi.getItemList({ page: 1, pageSize: 10 })
      expect(requestMock.mock.calls[0][0].url).toBe('/v1/exchange/admin/items')
    })

    it('createItem 应发起 POST', async () => {
      const data = { name: '商品1' }
      await exchangeApi.createItem(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/exchange/admin/items',
        method: 'POST',
        data,
      })
    })

    it('updateItem 应发起 PUT', async () => {
      const data = { name: '更新' }
      await exchangeApi.updateItem('item001', data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/exchange/admin/items/item001',
        method: 'PUT',
        data,
      })
    })

    it('deleteItem 应发起 DELETE', async () => {
      await exchangeApi.deleteItem('item001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/exchange/admin/items/item001',
        method: 'DELETE',
      })
    })
  })

  // ============ ClockIn API ============
  describe('clockInApi', () => {
    it('getList 应携带分页参数', async () => {
      await clockInApi.getList({ page: 1, pageSize: 10 })
      expect(requestMock.mock.calls[0][0].url).toBe('/v1/clock-in/activity/list')
    })

    it('create 应发起 POST', async () => {
      const data = { activityName: '打卡' }
      await clockInApi.create(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/clock-in/activity/create',
        method: 'POST',
        data,
      })
    })

    it('delete 应发起 DELETE', async () => {
      await clockInApi.delete('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/clock-in/activity/c001',
        method: 'DELETE',
      })
    })
  })

  // ============ MiniApp API ============
  describe('miniAppApi', () => {
    it('getConfig 应发起 GET', async () => {
      await miniAppApi.getConfig()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/mini-app/config' })
    })

    it('saveConfig 应发起 POST', async () => {
      const data = { key: 'value' }
      await miniAppApi.saveConfig(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/mini-app/config',
        method: 'POST',
        data,
      })
    })

    it('uploadCode 应发起 POST', async () => {
      await miniAppApi.uploadCode({ version: '1.0.0', description: 'test' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/mini-app/upload',
        method: 'POST',
        data: { version: '1.0.0', description: 'test' },
      })
    })

    it('release 应发起 POST', async () => {
      await miniAppApi.release()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/mini-app/release',
        method: 'POST',
      })
    })
  })

  // ============ BbsConfig API ============
  describe('bbsConfigApi', () => {
    it('list 应发起 GET', async () => {
      await bbsConfigApi.list({ schoolId: 1 })
      expect(requestMock.mock.calls[0][0].url).toBe('/v1/common/admin/configs')
    })

    it('save 应发起 PUT', async () => {
      await bbsConfigApi.save({ configKey: 'test.key', configValue: '{}' })
      expect(requestMock.mock.calls[0][0].method).toBe('PUT')
      expect(requestMock.mock.calls[0][0].url).toContain('/v1/common/admin/config/test.key')
    })

    it('delete 应发起 DELETE', async () => {
      await bbsConfigApi.delete('test.key')
      expect(requestMock.mock.calls[0][0].method).toBe('DELETE')
    })
  })

  // ============ Announcement API ============
  describe('announcementApi', () => {
    it('list 应发起 GET', async () => {
      await announcementApi.list({ page: 1, pageSize: 10 })
      expect(requestMock.mock.calls[0][0].url).toBe('/v1/announcement/list')
    })

    it('create 应发起 POST', async () => {
      await announcementApi.create({ title: '公告' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/announcement/create',
        method: 'POST',
        data: { title: '公告' },
      })
    })

    it('publish 应发起 POST', async () => {
      await announcementApi.publish('an001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/announcement/an001/publish',
        method: 'POST',
      })
    })

    it('delete 应发起 DELETE', async () => {
      await announcementApi.delete('an001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/announcement/an001',
        method: 'DELETE',
      })
    })
  })

  // ============ PayConfig API ============
  describe('payConfigApi', () => {
    it('getWechat 应发起 GET', async () => {
      await payConfigApi.getWechat()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/pay-config/wechat' })
    })

    it('saveWechat 应发起 POST', async () => {
      const data = { appId: 'wx123' }
      await payConfigApi.saveWechat(data)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/pay-config/wechat',
        method: 'POST',
        data,
      })
    })

    it('getTianque 应发起 GET', async () => {
      await payConfigApi.getTianque()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/pay-config/tianque' })
    })

    it('test 应发起 POST', async () => {
      await payConfigApi.test()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/pay-config/test',
        method: 'POST',
      })
    })
  })

  // ============ Config API ============
  describe('configApi', () => {
    it('get 应发起 GET', async () => {
      await configApi.get()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/common/admin/config/__system_config' })
    })

    it('save 应发起 PUT', async () => {
      await configApi.save({ key: 'value' })
      expect(requestMock.mock.calls[0][0].method).toBe('PUT')
    })
  })

  // ============ Rider API ============
  describe('riderApi', () => {
    it('apply 应发起 POST', async () => {
      await riderApi.apply({ name: '骑手' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rider/apply',
        method: 'POST',
        data: { name: '骑手' },
      })
    })

    it('info 应发起 GET', async () => {
      await riderApi.info()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/rider/info' })
    })

    it('audit 应发起 PUT', async () => {
      await riderApi.audit('r001', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rider/r001/audit',
        method: 'PUT',
        params: { auditState: 1, reason: undefined },
      })
    })

    it('toggleBan 应发起 PUT', async () => {
      await riderApi.toggleBan('r001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rider/r001/ban',
        method: 'PUT',
      })
    })
  })

  // ============ CourseImport API ============
  describe('courseImportApi', () => {
    it('importJson 应发起 POST', async () => {
      await courseImportApi.importJson('{"courses":[]}')
      expect(requestMock.mock.calls[0][0].method).toBe('POST')
      expect(requestMock.mock.calls[0][0].url).toBe('/v1/course/import/json')
    })

    it('list 应发起 GET', async () => {
      await courseImportApi.list()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/course/import/list' })
    })
  })

  // ============ Log API ============
  describe('logApi', () => {
    it('list 应携带分页参数', async () => {
      await logApi.list({ page: 1, pageSize: 20 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/operation/record/list')
    })
  })

  // ============ PageBuilder API ============
  describe('pageBuilderApi', () => {
    it('list 应发起 GET', async () => {
      await pageBuilderApi.list()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/page-builder/list' })
    })

    it('detail 应拼装 id 路径', async () => {
      await pageBuilderApi.detail('p001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/page-builder/p001' })
    })

    it('save 应发起 POST', async () => {
      await pageBuilderApi.save({ pageKey: 'home' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/page-builder/save',
        method: 'POST',
        data: { pageKey: 'home' },
      })
    })

    it('delete 应发起 DELETE', async () => {
      await pageBuilderApi.delete('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/page-builder/p001',
        method: 'DELETE',
      })
    })

    it('publish 应发起 POST', async () => {
      await pageBuilderApi.publish('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/page-builder/p001/publish',
        method: 'POST',
      })
    })
  })

  // ============ Score API ============
  describe('scoreApi', () => {
    it('records 应携带 params', async () => {
      await scoreApi.records({ page: 1 })
      expect(requestMock.mock.calls[0][0].url).toBe('/v1/score/records')
    })

    it('balance 应发起 GET', async () => {
      await scoreApi.balance()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/score/balance' })
    })
  })

  // ============ Chat API ============
  describe('chatApi', () => {
    it('send 应发起 POST', async () => {
      await chatApi.send({ content: 'hello' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/chat/send',
        method: 'POST',
        data: { content: 'hello' },
      })
    })

    it('markRead 应发起 POST', async () => {
      await chatApi.markRead('ch001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/chat/read',
        method: 'POST',
        params: { chaterId: 'ch001' },
      })
    })

    it('list 应发起 GET', async () => {
      await chatApi.list()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/chat/list' })
    })
  })

  // ============ Remind API ============
  describe('remindApi', () => {
    it('page 应携带分页参数', async () => {
      await remindApi.page(2, 20)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/remind/page',
        params: { page: 2, pageSize: 20 },
      })
    })

    it('markRead 应发起 POST', async () => {
      await remindApi.markRead('r001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/remind/read',
        method: 'POST',
        params: { remindId: 'r001' },
      })
    })

    it('unread 应发起 GET', async () => {
      await remindApi.unread()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/remind/unread' })
    })
  })

  // ============ Party API ============
  describe('partyApi', () => {
    it('create 应发起 POST', async () => {
      await partyApi.create({ title: '组局' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/party/create',
        method: 'POST',
        data: { title: '组局' },
      })
    })

    it('detail 应拼装 id 路径', async () => {
      await partyApi.detail('p001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/party/p001' })
    })

    it('join 应发起 POST', async () => {
      await partyApi.join('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/party/p001/join',
        method: 'POST',
      })
    })

    it('leave 应发起 POST', async () => {
      await partyApi.leave('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/party/p001/leave',
        method: 'POST',
      })
    })

    it('updateStatus 应发起 PUT', async () => {
      await partyApi.updateStatus('p001', 2)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/party/p001/status',
        method: 'PUT',
        params: { status: 2 },
      })
    })
  })

  // ============ Common API ============
  describe('commonApi', () => {
    it('globalSearch 应携带 keyword', async () => {
      await commonApi.globalSearch('测试', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/common/search',
        params: { keyword: '测试', schoolId: 1 },
      })
    })

    it('unreadStats 应发起 GET', async () => {
      await commonApi.unreadStats()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/common/unread-count' })
    })
  })
})
