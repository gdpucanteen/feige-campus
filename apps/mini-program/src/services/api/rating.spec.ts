/**
 * 小程序 Rating API 单元测试
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'

const requestMock = vi.fn<(config: Record<string, unknown>) => Promise<unknown>>()
requestMock.mockResolvedValue(undefined)

vi.mock('./core', () => ({
  request: (config: Record<string, unknown>) => requestMock(config),
}))

import { ratingApi } from './rating'

describe('Rating API', () => {
  beforeEach(() => {
    requestMock.mockClear()
    requestMock.mockResolvedValue(undefined)
  })

  it('categoryList 应携带 schoolId', async () => {
    await ratingApi.categoryList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/category/list',
      params: { schoolId: 1 },
    })
  })

  it('categoryCreate 应发起 POST', async () => {
    const data = { categoryName: '分类', schoolId: 1 }
    await ratingApi.categoryCreate(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/category/create',
      method: 'POST',
      data,
    })
  })

  it('categoryDelete 应发起 DELETE', async () => {
    await ratingApi.categoryDelete('cat001')
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/category/delete/cat001',
      method: 'DELETE',
    })
  })

  it('objectList 应携带参数', async () => {
    await ratingApi.objectList({ schoolId: 1, categoryId: 2 })
    expect(requestMock.mock.calls[0][0].url).toBe('/v1/rating/object/list')
  })

  it('objectDetail 应拼装路径', async () => {
    await ratingApi.objectDetail(42)
    expect(requestMock).toHaveBeenCalledWith({ url: '/v1/rating/object/42' })
  })

  it('objectCreate 应发起 POST', async () => {
    const data = { objectName: '对象', schoolId: 1 }
    await ratingApi.objectCreate(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/object/create',
      method: 'POST',
      data,
    })
  })

  it('score 应发起 POST', async () => {
    const data = { objectId: 1, score: 5 }
    await ratingApi.score(data)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/score',
      method: 'POST',
      data,
    })
  })

  it('scoreList 应携带 objectId', async () => {
    await ratingApi.scoreList(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/score/list',
      params: { objectId: 1 },
    })
  })

  it('scoreLike 应发起 POST', async () => {
    await ratingApi.scoreLike(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/v1/rating/score/1/like',
      method: 'POST',
    })
  })
})
