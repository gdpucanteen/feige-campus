/**
 * 小程序 Party API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { partyApi } from './party'

describe('Party API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('create 应发起 POST', async () => {
    const data = { title: '组局' }
    await partyApi.create(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/create',
      method: 'POST',
      data,
    })
  })

  it('list 应携带 params', async () => {
    await partyApi.list({ page: 1, pageSize: 10 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/list',
      params: { page: 1, pageSize: 10 },
    })
  })

  it('detail 应拼装 id 路径 (string)', async () => {
    await partyApi.detail('p001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/party/p001' })
  })

  it('detail 应拼装 id 路径 (number)', async () => {
    await partyApi.detail(123)
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/party/123' })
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

  it('kindList 默认不传 schoolId', async () => {
    await partyApi.kindList()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/kind-list',
      params: undefined,
    })
  })

  it('kindList 传 schoolId', async () => {
    await partyApi.kindList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/kind-list',
      params: { schoolId: 1 },
    })
  })

  it('applicants 应拼装路径', async () => {
    await partyApi.applicants('p001')
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/party/p001/applicants' })
  })

  it('approve 应发起 POST', async () => {
    await partyApi.approve('p001', 'u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/p001/approve/u001',
      method: 'POST',
    })
  })

  it('reject 应发起 POST', async () => {
    await partyApi.reject('p001', 'u001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/p001/reject/u001',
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

  it('totalPeople 默认不传 schoolId', async () => {
    await partyApi.totalPeople()
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/party/total-people',
      params: undefined,
    })
  })

  it('myJoins, myPosts and search forward pagination params', async () => {
    const params = { page: 1, pageSize: 10, keyword: '桌游' }
    await partyApi.myJoins(params)
    await partyApi.myPosts(params)
    await partyApi.search(params)
    expect(requestMock.mock.calls).toEqual([
      [{ url: '/v1/party/my-joins', params }],
      [{ url: '/v1/party/my-posts', params }],
      [{ url: '/v1/party/search', params }],
    ])
  })
})
