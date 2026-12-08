import { describe, expect, it, vi } from 'vitest'

const client = vi.hoisted(() => ({
  get: vi.fn().mockResolvedValue({}),
  post: vi.fn().mockResolvedValue({}),
}))

vi.mock('./client', () => ({ apiClient: client }))

import {
  getSecondhandHandoff,
  issueSecondhandHandoff,
  revokeSecondhandHandoff,
  verifySecondhandHandoff,
} from './secondhand-handoff'

describe('二手交接 API', () => {
  it('按订单调用状态、发起、撤回和核验接口', async () => {
    const options = { skipCache: false }
    await getSecondhandHandoff('order/1', options)
    await issueSecondhandHandoff('order/1', 2, options)
    await revokeSecondhandHandoff('order/1', 3, options)
    await verifySecondhandHandoff('order/1', 4, '123456', options)
    expect(client.get).toHaveBeenCalledWith('/api/v2/secondhand/orders/order/1/handoff', undefined,
      { skipCache: true })
    expect(client.post).toHaveBeenCalledTimes(3)
    expect(client.post).toHaveBeenNthCalledWith(3, '/api/v2/secondhand/orders/order/1/handoff/verify',
      { expectedVersion: 4, code: '123456' }, { skipCache: false, skipRetry: true })
  })
})
