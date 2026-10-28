import Taro from '@tarojs/taro'

/**
 * 举报防滥用前端限频（本地冷却窗）。
 *
 * <p>模型：服务端按账号裁决真实的举报频控（429 RATE_LIMITED），前端这层只是**第一道礼貌闸**——
 * 同一次举报提交成功后 60 秒内，再次打开举报向导时提示"平台核实中、无需重复提交"，
 * 挡住手抖连点与"提交没反应"的重复点击。它不构成安全边界，也不替代服务端裁决；
 * 冷却窗只是设备本地的阅读偏好级事实，换设备/清缓存即失效。
 *
 * <p>与服务端频控的关系：服务端 429 由 {@link errorTextOf} 原样上屏信封文案；
 * 本模块只负责"提交成功后短时间内别再开向导重复报"的前端提示。
 */

/** 存储键：带 v2 前缀，与 admin.mode / hidden-contents 同命名口径。 */
export const REPORT_GUARD_STORAGE_KEY = 'feige.v2.report.last-at'

/** 本地冷却窗：提交成功后 60 秒内再次打开向导时提示。 */
export const REPORT_COOLDOWN_MS = 60_000

function readLastAt(): number {
  try {
    const raw = Taro.getStorageSync(REPORT_GUARD_STORAGE_KEY)
    const value = Number(raw)
    return Number.isFinite(value) && value > 0 ? value : 0
  } catch {
    return 0
  }
}

/** 距冷却窗结束还剩多少毫秒；已出窗返回 0。 */
export function reportCooldownRemainingMs(now: number = Date.now()): number {
  const lastAt = readLastAt()
  if (lastAt <= 0) return 0
  const remaining = REPORT_COOLDOWN_MS - (now - lastAt)
  return remaining > 0 ? remaining : 0
}

/** 是否仍在冷却窗内（true = 打开向导前应先提示）。 */
export function isReportInCooldown(now: number = Date.now()): boolean {
  return reportCooldownRemainingMs(now) > 0
}

/** 提交成功后打戳：开启本地冷却窗。存储失败仅退化为本次会话不持久，不阻塞提交成功反馈。 */
export function markReportSubmitted(now: number = Date.now()): void {
  try {
    Taro.setStorageSync(REPORT_GUARD_STORAGE_KEY, now)
  } catch {
    // 存储不可用：冷却窗不跨刷新，与 admin.mode 同降级口径。
  }
}
