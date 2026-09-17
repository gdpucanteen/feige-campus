/**
 * 敏感词 API (P1-9)
 * 从后端拉取启用的敏感词列表，用于客户端轻量级检测
 */
import { request } from './core'

export const sensitiveWordApi = {
  /** 获取启用的敏感词列表（公开接口，无需登录） */
  getEnabledWords: () =>
    request<string[]>({ url: '/v1/sensitive-words/list', skipCache: false }),
}
