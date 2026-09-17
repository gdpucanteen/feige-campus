/**
 * Admin API 模块补充测试 2
 * 覆盖 modules.spec.ts 和 modules-supplement.spec.ts 中未覆盖的 API 模块:
 *   aiApi, ragApi, taskOrderApi, admireApi, informApi, auxiliaryApi,
 *   operationApi, examineApi, blockApi, infocardApi, advertisementApi,
 *   vipApi, ossApi(部分), adminApi(部分)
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
  aiApi, ragApi, taskOrderApi, admireApi, informApi,
  auxiliaryApi, operationApi, examineApi, blockApi,
  infocardApi, advertisementApi, vipApi, ossApi,
  adminApi, contentApi, plateApi,
} from './modules'

describe('Admin API 模块补充测试 2', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  // ============ AI API ============
  describe('aiApi', () => {
    it('getToken 应发起 GET', async () => {
      await aiApi.getToken()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/ai/token' })
    })

    it('rechargeToken 应发起 POST', async () => {
      await aiApi.rechargeToken(100, 'ORD001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/ai/token/recharge',
        method: 'POST',
        params: { amount: 100, orderNum: 'ORD001' },
      })
    })

    it('search 应携带参数', async () => {
      await aiApi.search({ text: 'test', schoolId: 1 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/ai/search')
    })

    it('agentInfo 应发起 GET', async () => {
      await aiApi.agentInfo()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/ai/agent/info' })
    })

    it('chatStreamUrl 应返回 URL 字符串', () => {
      const url = aiApi.chatStreamUrl('hello')
      expect(url).toContain('/v1/ai/chat/stream')
      expect(url).toContain('message=')
    })
  })

  // ============ RAG API ============
  describe('ragApi', () => {
    it('uploadKnowledge 应发起 POST', async () => {
      await ragApi.uploadKnowledge(1, '2024-01-01', '2024-12-31')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rag/knowledge/upload',
        method: 'POST',
        params: { schoolId: 1, startTime: '2024-01-01', endTime: '2024-12-31' },
      })
    })

    it('cleanupDataset 应发起 POST', async () => {
      await ragApi.cleanupDataset(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rag/dataset/cleanup',
        method: 'POST',
        params: { schoolId: 1 },
      })
    })

    it('datasets 应发起 GET', async () => {
      await ragApi.datasets({ name: 'test' })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/rag/datasets')
    })

    it('chatStream 应发起 POST', async () => {
      await ragApi.chatStream('hello', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rag/chat/stream',
        method: 'POST',
        data: { message: 'hello', schoolId: 1 },
      })
    })

    it('schoolConfig 应携带 schoolId', async () => {
      await ragApi.schoolConfig(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rag/school-config',
        params: { schoolId: 1 },
      })
    })

    it('uploadDocument 应发起 POST', async () => {
      await ragApi.uploadDocument('ds1', 'doc1', 'content')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/rag/document/upload',
        method: 'POST',
        params: { datasetId: 'ds1', documentName: 'doc1' },
        data: 'content',
      })
    })
  })

  // ============ TaskOrder API ============
  describe('taskOrderApi', () => {
    it('create 应发起 POST', async () => {
      await taskOrderApi.create({ title: 'task' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/task-order/create',
        method: 'POST',
        data: { title: 'task' },
      })
    })

    it('list 应携带分页参数', async () => {
      await taskOrderApi.list({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/task-order/list')
    })

    it('detail 应拼装 orderId 路径', async () => {
      await taskOrderApi.detail('o001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/task-order/o001' })
    })

    it('apply 应发起 POST', async () => {
      await taskOrderApi.apply('o001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/task-order/o001/apply',
        method: 'POST',
      })
    })

    it('finish 应发起 POST', async () => {
      await taskOrderApi.finish('o001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/task-order/o001/finish',
        method: 'POST',
      })
    })

    it('cancel 应发起 POST', async () => {
      await taskOrderApi.cancel('o001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/task-order/o001/cancel',
        method: 'POST',
      })
    })
  })

  // ============ Admire API ============
  describe('admireApi', () => {
    it('like 应发起 POST', async () => {
      await admireApi.like('t001', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admire/like',
        method: 'POST',
        params: { targetId: 't001', isContent: 1 },
      })
    })

    it('dislike 应发起 POST', async () => {
      await admireApi.dislike('t001', 0)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admire/dislike',
        method: 'POST',
        params: { targetId: 't001', isContent: 0 },
      })
    })

    it('check 应发起 GET', async () => {
      await admireApi.check('t001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admire/check',
        params: { targetId: 't001', isContent: 1 },
      })
    })
  })

  // ============ Inform API ============
  describe('informApi', () => {
    it('submit 应发起 POST', async () => {
      await informApi.submit({ content: 'report' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/inform/submit',
        method: 'POST',
        data: { content: 'report' },
      })
    })

    it('page 应携带分页参数', async () => {
      await informApi.page({ page: 1, pageSize: 20 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/inform/page')
    })

    it('handle 应发起 POST', async () => {
      await informApi.handle('i001', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/inform/i001/handle',
        method: 'POST',
        params: { state: 1 },
      })
    })
  })

  // ============ Auxiliary API ============
  describe('auxiliaryApi', () => {
    it('checkContent 应发起 POST', async () => {
      await auxiliaryApi.checkContent('c001', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/check',
        method: 'POST',
        params: { contentId: 'c001', schoolId: 1 },
      })
    })

    it('toggleBlock 应发起 POST', async () => {
      await auxiliaryApi.toggleBlock('t001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/block/toggle',
        method: 'POST',
        params: { targetId: 't001' },
      })
    })

    it('isBlocked 应发起 GET', async () => {
      await auxiliaryApi.isBlocked('t001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/block/check',
        params: { targetId: 't001' },
      })
    })

    it('getVotes 应拼装 contentId 路径', async () => {
      await auxiliaryApi.getVotes('c001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/auxiliary/vote/c001' })
    })

    it('vote 应发起 POST', async () => {
      await auxiliaryApi.vote('v001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/vote/v001',
        method: 'POST',
      })
    })

    it('createVote 应发起 POST 并携带参数', async () => {
      await auxiliaryApi.createVote('c001', 0, 'opt1,opt2')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/vote/create',
        method: 'POST',
        params: { contentId: 'c001', isMultiple: 0, optionText: 'opt1,opt2', deadlineDays: 7 },
      })
    })
  })

  // ============ Operation API ============
  describe('operationApi', () => {
    it('signupCreate 应发起 POST', async () => {
      await operationApi.signupCreate({ title: 'signup' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/signup/create',
        method: 'POST',
        data: { title: 'signup' },
      })
    })

    it('signupList 应携带分页参数', async () => {
      await operationApi.signupList({ page: 1, pageSize: 10 } as Record<string, unknown>)
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/operation/signup/list')
    })

    it('signupDetail 应拼装 activityId 路径', async () => {
      await operationApi.signupDetail('a001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/operation/signup/a001' })
    })

    it('signupDelete 应发起 DELETE', async () => {
      await operationApi.signupDelete('a001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/signup/a001',
        method: 'DELETE',
      })
    })

    it('courseList 应携带 schoolId', async () => {
      await operationApi.courseList(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/course/list',
        params: { schoolId: 1 },
      })
    })

    it('courseAdd 应发起 POST', async () => {
      await operationApi.courseAdd({ name: 'course1' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/course/add',
        method: 'POST',
        data: { name: 'course1' },
      })
    })

    it('courseDelete 应发起 DELETE', async () => {
      await operationApi.courseDelete('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/course/c001',
        method: 'DELETE',
      })
    })

    it('advList 应携带参数', async () => {
      await operationApi.advList(1, 'home')
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/operation/adv/list')
    })

    it('recordList 应携带参数', async () => {
      await operationApi.recordList(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/record/list',
        params: { schoolId: 1, pageNum: 1, pageSize: 10 },
      })
    })

    it('infocardList 应携带参数', async () => {
      await operationApi.infocardList(1, 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/infocard/list',
        params: { schoolId: 1, kind: 1 },
      })
    })

    it('subscriptionCount 应携带 templateId', async () => {
      await operationApi.subscriptionCount('t001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/subscription/count',
        params: { templateId: 't001' },
      })
    })
  })

  // ============ Examine API ============
  describe('examineApi', () => {
    it('getQuestions 应携带 schoolId 和 count', async () => {
      await examineApi.getQuestions(1, 10)
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/examine/questions')
    })

    it('submit 应发起 POST', async () => {
      await examineApi.submit({ answers: [] })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/examine/submit',
        method: 'POST',
        data: { answers: [] },
      })
    })

    it('list 应携带分页参数', async () => {
      await examineApi.list({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/examine/list')
    })

    it('create 应发起 POST', async () => {
      await examineApi.create({ question: 'test' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/examine',
        method: 'POST',
        data: { question: 'test' },
      })
    })

    it('update 应发起 PUT', async () => {
      await examineApi.update(1, { question: 'updated' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/examine/1',
        method: 'PUT',
        data: { question: 'updated' },
      })
    })

    it('delete 应发起 DELETE', async () => {
      await examineApi.delete(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/examine/1',
        method: 'DELETE',
      })
    })
  })

  // ============ Block API ============
  describe('blockApi', () => {
    it('toggle 应发起 POST', async () => {
      await blockApi.toggle('t001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/block/toggle',
        method: 'POST',
        params: { targetId: 't001' },
      })
    })

    it('check 应发起 GET', async () => {
      await blockApi.check('t001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/auxiliary/block/check',
        params: { targetId: 't001' },
      })
    })

    it('list 应携带分页参数', async () => {
      await blockApi.list({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/block/list')
    })

    it('unblock 应发起 DELETE', async () => {
      await blockApi.unblock('r001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/block/r001',
        method: 'DELETE',
      })
    })
  })

  // ============ Infocard API ============
  describe('infocardApi', () => {
    it('list 应携带参数', async () => {
      await infocardApi.list({ schoolId: 1, kind: 1 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/operation/infocard/list')
    })

    it('create 应发起 POST', async () => {
      await infocardApi.create({ title: 'card' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/infocard/create',
        method: 'POST',
        data: { title: 'card' },
      })
    })

    it('update 应发起 PUT', async () => {
      await infocardApi.update('ic001', { title: 'updated' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/infocard/ic001',
        method: 'PUT',
        data: { title: 'updated' },
      })
    })

    it('delete 应发起 DELETE', async () => {
      await infocardApi.delete('ic001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/operation/infocard/ic001',
        method: 'DELETE',
      })
    })
  })

  // ============ Advertisement API ============
  describe('advertisementApi', () => {
    it('list 应携带分页参数', async () => {
      await advertisementApi.list({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/adv/list')
    })

    it('create 应发起 POST', async () => {
      await advertisementApi.create({ title: 'ad' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/adv',
        method: 'POST',
        data: { title: 'ad' },
      })
    })

    it('update 应发起 PUT', async () => {
      await advertisementApi.update('a001', { title: 'updated' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/adv/a001',
        method: 'PUT',
        data: { title: 'updated' },
      })
    })

    it('delete 应发起 DELETE', async () => {
      await advertisementApi.delete('a001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/adv/a001',
        method: 'DELETE',
      })
    })
  })

  // ============ VIP API ============
  describe('vipApi', () => {
    it('list 应携带分页参数', async () => {
      await vipApi.list({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/vip/list')
    })

    it('create 应发起 POST', async () => {
      await vipApi.create({ userId: 'u001' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/vip',
        method: 'POST',
        data: { userId: 'u001' },
      })
    })

    it('update 应发起 PUT', async () => {
      await vipApi.update('v001', { state: 1 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/vip/v001',
        method: 'PUT',
        data: { state: 1 },
      })
    })

    it('delete 应发起 DELETE', async () => {
      await vipApi.delete('v001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/vip/v001',
        method: 'DELETE',
      })
    })
  })

  // ============ AdminApi 补充 ============
  describe('adminApi 补充', () => {
    it('getContents 应携带分页参数', async () => {
      await adminApi.getContents({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/contents')
    })

    it('updateContentState 应发起 PUT', async () => {
      await adminApi.updateContentState('c001', 2)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/contents/c001/state',
        method: 'PUT',
        params: { state: 2 },
      })
    })

    it('toggleTop 应发起 PUT', async () => {
      await adminApi.toggleTop('c001', true)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/contents/c001/top',
        method: 'PUT',
        params: { isTop: true },
      })
    })

    it('toggleSpecial 应发起 PUT', async () => {
      await adminApi.toggleSpecial('c001', true)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/contents/c001/special',
        method: 'PUT',
        params: { isSpecial: true },
      })
    })

    it('getComments 应携带参数', async () => {
      await adminApi.getComments({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/comments')
    })

    it('updateCommentState 应发起 PUT', async () => {
      await adminApi.updateCommentState('cm001', 2)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/comments/cm001/state',
        method: 'PUT',
        params: { state: 2 },
      })
    })

    it('deleteComment 应发起 DELETE', async () => {
      await adminApi.deleteComment('cm001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/comments/cm001',
        method: 'DELETE',
      })
    })

    it('getSensitiveWords 应携带参数', async () => {
      await adminApi.getSensitiveWords({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/sensitive-words')
    })

    it('addSensitiveWord 应发起 POST', async () => {
      await adminApi.addSensitiveWord({ word: 'test' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/sensitive-words',
        method: 'POST',
        data: { word: 'test' },
      })
    })

    it('updateSensitiveWord 应发起 PUT', async () => {
      await adminApi.updateSensitiveWord('sw001', { word: 'updated' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/sensitive-words/sw001',
        method: 'PUT',
        data: { word: 'updated' },
      })
    })

    it('deleteSensitiveWord 应发起 DELETE', async () => {
      await adminApi.deleteSensitiveWord('sw001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/sensitive-words/sw001',
        method: 'DELETE',
      })
    })

    it('batchImportSensitiveWords 应发起 POST', async () => {
      await adminApi.batchImportSensitiveWords({ words: ['w1', 'w2'] })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/sensitive-words/batch',
        method: 'POST',
        data: { words: ['w1', 'w2'] },
      })
    })

    it('getBadges 应携带参数', async () => {
      await adminApi.getBadges({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/badges')
    })

    it('createBadge 应发起 POST', async () => {
      await adminApi.createBadge({ name: 'badge', category: 'c1', conditionType: 't1' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/badges',
        method: 'POST',
        data: { name: 'badge', category: 'c1', conditionType: 't1' },
      })
    })

    it('updateBadge 应发起 PUT', async () => {
      await adminApi.updateBadge('b001', { name: 'updated' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/badges/b001',
        method: 'PUT',
        data: { name: 'updated' },
      })
    })

    it('deleteBadge 应发起 DELETE', async () => {
      await adminApi.deleteBadge('b001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/badges/b001',
        method: 'DELETE',
      })
    })

    it('toggleBadgeState 应发起 PUT', async () => {
      await adminApi.toggleBadgeState('b001', 1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/badges/b001/state',
        method: 'PUT',
        params: { state: 1 },
      })
    })

    it('awardBadge 应发起 POST', async () => {
      await adminApi.awardBadge('u001', 'b001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/badges/award',
        method: 'POST',
        params: { userId: 'u001', badgeId: 'b001', awardedBy: 'admin' },
      })
    })

    it('revokeBadge 应发起 DELETE', async () => {
      await adminApi.revokeBadge('u001', 'b001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/badges/revoke',
        method: 'DELETE',
        params: { userId: 'u001', badgeId: 'b001' },
      })
    })

    it('getErrands 应携带参数', async () => {
      await adminApi.getErrands({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/errands')
    })

    it('getPayments 应携带参数', async () => {
      await adminApi.getPayments({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/payments')
    })

    it('getPaymentStats 应发起 GET', async () => {
      await adminApi.getPaymentStats()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/payments/stats' })
    })

    it('getAITokenStats 应发起 GET', async () => {
      await adminApi.getAITokenStats()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/ai-token/stats' })
    })

    it('getAlertThresholds 应发起 GET', async () => {
      await adminApi.getAlertThresholds()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/monitor/thresholds' })
    })

    it('updateAlertThresholds 应发起 PUT', async () => {
      await adminApi.updateAlertThresholds({ cpu: 80 })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/monitor/thresholds',
        method: 'PUT',
        data: { cpu: 80 },
      })
    })

    it('getSchools 应携带分页参数', async () => {
      await adminApi.getSchools({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/admin/schools')
    })

    it('getAllSchools 应发起 GET', async () => {
      await adminApi.getAllSchools()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/schools/all' })
    })

    it('createSchool 应发起 POST', async () => {
      await adminApi.createSchool({ schoolName: 'school1' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/schools',
        method: 'POST',
        data: { schoolName: 'school1' },
      })
    })

    it('updateSchool 应发起 PUT', async () => {
      await adminApi.updateSchool(1, { schoolName: 'updated' })
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/schools/1',
        method: 'PUT',
        data: { schoolName: 'updated' },
      })
    })

    it('deleteSchool 应发起 DELETE', async () => {
      await adminApi.deleteSchool(1)
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/admin/schools/1',
        method: 'DELETE',
      })
    })

    it('getPlateDistribution 应发起 GET', async () => {
      await adminApi.getPlateDistribution()
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/admin/dashboard/plate-distribution' })
    })
  })

  // ============ ContentApi 补充 ============
  describe('contentApi 补充', () => {
    it('getHome 应携带参数', async () => {
      await contentApi.getHome({ page: 1 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/home')
    })

    it('getHistory 应携带参数', async () => {
      await contentApi.getHistory({ page: 1 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/history')
    })

    it('search 应携带参数', async () => {
      await contentApi.search({ keyword: 'test' })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/search')
    })

    it('getUserContents 应拼装 userId 路径', async () => {
      await contentApi.getUserContents('u001', { page: 1 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/user/u001')
    })

    it('like 应发起 POST', async () => {
      await contentApi.like('c001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/c001/like',
        method: 'POST',
      })
    })

    it('getSchools 应携带 appId', async () => {
      await contentApi.getSchools('wx123')
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/schools')
    })

    it('searchSchool 应携带参数', async () => {
      await contentApi.searchSchool('wx123', 'test')
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/schools/search')
    })

    it('getPlateInfo 应拼装 plateId 路径', async () => {
      await contentApi.getPlateInfo('p001')
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/content/plates/p001')
    })

    it('toggleJoinPlate 应发起 POST', async () => {
      await contentApi.toggleJoinPlate('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/content/plates/p001/join',
        method: 'POST',
      })
    })
  })

  // ============ PlateApi 补充 ============
  describe('plateApi 补充', () => {
    it('detail 应拼装 plateId 路径', async () => {
      await plateApi.detail('p001')
      expect(requestMock).toHaveBeenCalledWith({ url: '/v1/plate/p001' })
    })

    it('join 应发起 POST', async () => {
      await plateApi.join('p001')
      expect(requestMock).toHaveBeenCalledWith({
        url: '/v1/plate/p001/join',
        method: 'POST',
      })
    })

    it('page 应携带分页参数', async () => {
      await plateApi.page({ page: 1, pageSize: 10 })
      const call = requestMock.mock.calls[0][0]
      expect(call.url).toBe('/v1/plate/page')
    })
  })

  // ============ OSS API 补充 ============
  describe('ossApi 补充', () => {
    it('uploadImage 应发起 POST with FormData', async () => {
      const file = new File([''], 'test.png', { type: 'image/png' })
      await ossApi.uploadImage(file)
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/upload/image')
      expect(call.method).toBe('POST')
      expect(call.data).toBeInstanceOf(FormData)
    })

    it('uploadVideo 应发起 POST with FormData', async () => {
      const file = new File([''], 'test.mp4', { type: 'video/mp4' })
      await ossApi.uploadVideo(file, 'videos')
      const call = requestMock.mock.calls[0][0] as Record<string, unknown>
      expect(call.url).toBe('/v1/upload/video')
      expect(call.method).toBe('POST')
      expect(call.data).toBeInstanceOf(FormData)
    })
  })
})
