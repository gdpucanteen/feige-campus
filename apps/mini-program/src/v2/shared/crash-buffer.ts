/**
 * 全局错误缓冲：telemetry 上报契约落地前，先把运行期崩溃留在内存环形缓冲里，
 * 供诊断页/客服排查读取。刻意不写 console（保持生产代码零控制台输出），
 * 也不做任何网络发送——那要等 /api/v2/telemetry 契约就位。
 */
const entries: string[] = []
const MAX_ENTRIES = 50

export function recordCrash(source: string, cause: unknown): void {
  const message = cause instanceof Error ? `${cause.name}: ${cause.message}` : String(cause)
  const at = new Date().toISOString()
  entries.push(`${at} [${source}] ${message}`)
  if (entries.length > MAX_ENTRIES) entries.shift()
}

export function crashReport(): readonly string[] {
  return [...entries]
}

export function clearCrashReport(): void {
  entries.length = 0
}
