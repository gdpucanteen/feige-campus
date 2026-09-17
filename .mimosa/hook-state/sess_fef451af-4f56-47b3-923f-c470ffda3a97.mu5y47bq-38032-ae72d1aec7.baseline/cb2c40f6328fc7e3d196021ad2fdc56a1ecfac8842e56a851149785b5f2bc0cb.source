/** Score API (ScoreRecordController - 2端点) */
import { request, type PageResult } from './core'

export const scoreApi = {
  records: (params: Record<string, string | number | boolean | undefined>) =>
    request<PageResult<unknown>>({ url: '/v1/score/records', params }),
  balance: () =>
    request<number>({ url: '/v1/score/balance' }),
}
