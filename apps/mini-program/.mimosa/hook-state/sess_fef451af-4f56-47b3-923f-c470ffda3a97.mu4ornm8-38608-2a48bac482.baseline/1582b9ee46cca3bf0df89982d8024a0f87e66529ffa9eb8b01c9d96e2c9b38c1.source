/** Task Center API (TaskCenterController - 2端点) */
import { request } from './core'

export interface DailyTask {
  code: string
  target: number
  reward: number
  progress: number
  claimed: boolean
}

export const taskApi = {
  daily: () => request<DailyTask[]>({ url: '/v1/task/daily' }),
  claim: (taskCode: string) =>
    request<{ reward: number }>({ url: `/v1/task/${taskCode}/claim`, method: 'POST' }),
}
