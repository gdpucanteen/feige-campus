import { describe, it, expect, vi } from 'vitest'

vi.mock('@tarojs/taro', () => ({
  default: new Proxy({}, { get: () => (..._args: unknown[]) => Promise.resolve({}) }),
}))

import * as api from './index'

describe('services/api public barrel', () => {
  it('exports every supported API module and shared helper', () => {
    const expected = [
      'request', 'BASE_URL', 'ApiError',
      'authApi', 'contentApi', 'commentApi', 'errandApi', 'partyApi',
      'secondhandApi', 'secondhandChatApi', 'chatApi', 'remindApi', 'searchApi',
      'scoreApi', 'ossApi', 'paymentApi', 'isVirtualPayResult', 'aiApi', 'ragApi',
      'lotteryApi', 'ratingApi', 'rewardApi', 'taskOrderApi', 'admireApi',
      'informApi', 'auxiliaryApi', 'operationApi', 'commonApi', 'pageBuilderApi',
      'walletApi', 'userApi', 'exchangeApi', 'clockInApi', 'normalizeClockInRecords',
      'activityApi', 'isActivitySignupOpen', 'eduSystemApi', 'sensitiveWordApi',
      'userLevelApi',
    ] as const

    for (const name of expected) {
      expect(api[name], `${name} should be publicly exported`).toBeDefined()
    }
  })
})
