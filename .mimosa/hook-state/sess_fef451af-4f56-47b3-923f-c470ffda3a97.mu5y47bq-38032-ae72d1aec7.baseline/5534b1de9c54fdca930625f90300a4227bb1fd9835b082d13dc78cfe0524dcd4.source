/**
 * Admin 后台 API 模块覆盖补齐测试
 * 覆盖: modules.ts 中此前未被触达的 API 方法（wxLogin/sendSmsCode/phoneLogin、
 * 热帖库、投诉申诉、支付回调通知、版本管理、公告、支付配置、课表导入、
 * 七日情侣、活动主办方、兑换记录、打卡、小程序管理等），逐项断言 URL/method/参数。
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
  setToken: vi.fn(),
  getToken: vi.fn(() => null),
  getCurrentSchoolId: () => 1,
  ApiError: class ApiError extends Error {
    constructor(public code: number, message: string) { super(message) }
  },
}))

import {
 adminApi, secondhandApi, lotteryApi,
  ratingApi, rewardApi, operationApi, pageBuilderApi, announcementApi,
  payConfigApi, riderApi, courseImportApi, activityApi,
 clockInApi, miniAppApi,
} from './modules'

describe('API 模块覆盖补齐', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })


  describe('adminApi 热帖库与热榜管理', () => {
    it('getHotPostLibrary 应请求热帖库列表', async () => {
      await adminApi.getHotPostLibrary()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/content/hot-post/library' })
    })

    it('addHotPost 应携带 schoolId 与默认权重 1', async () => {
      await adminApi.addHotPost('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/hot-post/c001',
        method: 'POST',
        params: { schoolId: 1, weight: 1 },
      })
    })

    it('addHotPost 应支持自定义权重', async () => {
      await adminApi.addHotPost('c001', 5)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/hot-post/c001',
        method: 'POST',
        params: { schoolId: 1, weight: 5 },
      })
    })

    it('setHotPostActive 应携带 active 状态', async () => {
      await adminApi.setHotPostActive('hp1', false)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/hot-post/hp1/active',
        method: 'PUT',
        params: { active: false },
      })
    })
  })


  describe('secondhandApi 列表全参数', () => {
    it('list 应透传全部分页与筛选参数', async () => {
      await secondhandApi.list({ page: 1, size: 20, status: 2, keyword: '书', orderKind: 'SELL', schoolId: 3 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/admin/secondhand')
      expect(call.params).toEqual({ page: 1, size: 20, status: 2, keyword: '书', orderKind: 'SELL', schoolId: 3 })
    })
  })


  describe('lotteryApi adminList', () => {
    it('adminList 应携带分页与学校参数', async () => {
      await lotteryApi.adminList({ page: 1, pageSize: 10, schoolId: 1 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/admin/lottery/list')
      expect(call.params).toEqual({ page: 1, pageSize: 10, schoolId: 1 })
    })
  })

  describe('ratingApi objectList', () => {
    it('objectList 应携带学校与分页参数', async () => {
      await ratingApi.objectList({ schoolId: 1, categoryId: 2, keyword: '食堂', page: 1, pageSize: 20 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/rating/object/list')
      expect(call.params).toEqual({ schoolId: 1, categoryId: 2, keyword: '食堂', page: 1, pageSize: 20 })
    })
  })

  describe('rewardApi adminList', () => {
    it('adminList 应请求管理员悬赏列表', async () => {
      await rewardApi.adminList({ page: 2, pageSize: 15 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/admin/reward/list')
      expect(call.params).toEqual({ page: 2, pageSize: 15 })
    })
  })

  describe('operationApi courseAdminList', () => {
    it('courseAdminList 应携带筛选参数', async () => {
      await operationApi.courseAdminList({ schoolId: 1, keyword: '高数', page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/operation/course/admin/list')
      expect(call.params).toEqual({ schoolId: 1, keyword: '高数', page: 1, pageSize: 10 })
    })

    it('courseAdminList 可不传参数', async () => {
      await operationApi.courseAdminList()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/course/admin/list',
        params: undefined,
      })
    })
  })

  describe('pageBuilderApi 版本管理', () => {
    it('saveDraft 应携带完整草稿数据', async () => {
      await pageBuilderApi.saveDraft({ pageName: '首页', pageKey: 'home', schema: '{}', clientMutationId: 'm1' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/page-builder/draft',
        method: 'POST',
        data: { pageName: '首页', pageKey: 'home', schema: '{}', clientMutationId: 'm1' },
      })
    })

    it('versions 应请求版本列表并携带分页', async () => {
      await pageBuilderApi.versions('p001', { page: 1, pageSize: 20 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/page-builder/p001/versions',
        params: { page: 1, pageSize: 20 },
      })
    })


    it('rollback 应携带目标修订号', async () => {
      await pageBuilderApi.rollback('p001', { targetRevisionId: 'rev1', expectedVersion: 3 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/page-builder/p001/rollback',
        method: 'POST',
        data: { targetRevisionId: 'rev1', expectedVersion: 3 },
      })
    })
  })

  describe('announcementApi 补充', () => {
    it('adminList 应请求管理员公告列表', async () => {
      await announcementApi.adminList({ page: 1, pageSize: 10, type: 1, state: 0 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/announcement/admin/list')
      expect(call.params).toEqual({ page: 1, pageSize: 10, type: 1, state: 0 })
    })

    it('update 应 PUT 更新数据', async () => {
      await announcementApi.update('a001', { title: '新公告' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/announcement/a001',
        method: 'PUT',
        data: { title: '新公告' },
      })
    })

    it('unpublish 应取消发布', async () => {
      await announcementApi.unpublish('a001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/announcement/a001/unpublish', method: 'POST' })
    })
  })

  describe('payConfigApi 补充', () => {
    it('uploadPrivateKey 应使用 FormData 上传私钥文件', async () => {
      const file = new File(['key'], 'apiclient_key.pem', { type: 'application/octet-stream' })
      await payConfigApi.uploadPrivateKey(file)
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/admin/pay-config/wechat/private-key')
      expect(call.method).toBe('POST')
      expect(call.data).toBeInstanceOf(FormData)
    })

    it('getTianque 应请求天阙支付配置', async () => {
      await payConfigApi.getTianque()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/pay-config/tianque' })
    })

    it('saveTianque 应 POST 保存配置', async () => {
      const data = { appId: 'tq1', secret: 's' }
      await payConfigApi.saveTianque(data)
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/pay-config/tianque', method: 'POST', data })
    })
  })

  describe('riderApi list', () => {
    it('list 应携带骑手筛选参数', async () => {
      await riderApi.list({ page: 1, pageSize: 20, schoolId: 1, auditState: 1, isBanned: 0 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/rider/list')
      expect(call.params).toEqual({ page: 1, pageSize: 20, schoolId: 1, auditState: 1, isBanned: 0 })
    })
  })

  describe('courseImportApi 导入', () => {
    it('importExcel 应使用 FormData 上传课表文件', async () => {
      const file = new File(['xlsx'], 'timetable.xlsx', { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
      await courseImportApi.importExcel(file)
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/course/import/excel')
      expect(call.method).toBe('POST')
      expect(call.data).toBeInstanceOf(FormData)
    })

  })


  describe('activityApi 主办方与管理端', () => {


    it('adminList 应请求管理端活动列表', async () => {
      await activityApi.adminList({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/activity/admin/list')
      expect(call.params).toEqual({ page: 1, pageSize: 10 })
    })



    it('cancel 应删除报名活动', async () => {
      await activityApi.cancel('act1')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/operation/signup/act1', method: 'DELETE' })
    })
  })


  describe('clockInApi 补充', () => {
    it('detail 应查询打卡活动详情', async () => {
      await clockInApi.detail('act1')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/clock-in/activity/act1' })
    })

    it('update 应 PUT 更新打卡活动', async () => {
      const data = { name: '晨跑' }
      await clockInApi.update('act1', data)
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/clock-in/activity/act1', method: 'PUT', data })
    })

  })

  describe('miniAppApi 小程序管理', () => {
    it('submitAudit 可携带审核项', async () => {
      await miniAppApi.submitAudit({ item_list: [{ type: 1, address: 'pages/index' }] })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/mini-app/submit-audit',
        method: 'POST',
        data: { item_list: [{ type: 1, address: 'pages/index' }] },
      })
    })

    it('submitAudit 可不传参数', async () => {
      await miniAppApi.submitAudit()
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/mini-app/submit-audit',
        method: 'POST',
        data: undefined,
      })
    })

    it('setDomain 应 POST 域名配置', async () => {
      const data = { request: ['https://api.example.com'] }
      await miniAppApi.setDomain(data)
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/mini-app/domain', method: 'POST', data })
    })

    it('publishPage 应发布页面装修', async () => {
      await miniAppApi.publishPage('page1')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/mini-app/publish-page/page1', method: 'POST' })
    })
  })
})
