/**
 * useRequestCancel composable 单元测试
 * 覆盖版本号机制、取消逻辑、过期请求丢弃
 */
import { describe, it, expect, vi } from 'vitest'

// Mock onUnmounted
vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return { ...actual, onUnmounted: (_fn: () => void) => { /* no-op */ } }
})

import { useRequestCancel } from './useRequestCancel'

describe('useRequestCancel', () => {
  it('初始 version 应为 0', () => {
    const { version } = useRequestCancel()
    expect(version.value).toBe(0)
  })

  it('run 应执行函数并返回结果', async () => {
    const { run } = useRequestCancel()
    const result = await run(async () => 42)
    expect(result).toBe(42)
  })

  it('cancel 后正在进行的请求应返回 null', async () => {
    const { run, cancel } = useRequestCancel()
    const slowFn = () => new Promise<number>(resolve => setTimeout(() => resolve(99), 100))

    const promise = run(slowFn)
    cancel()
    const result = await promise
    expect(result).toBeNull()
  })

  it('cancel 不应影响后续新请求', async () => {
    const { run, cancel } = useRequestCancel()
    cancel()
    const result = await run(async () => 'new result')
    expect(result).toBe('new result')
  })

  it('多次 run + cancel 应正确处理版本号', async () => {
    const { run, cancel } = useRequestCancel()
    const fn1 = () => new Promise<string>(resolve => setTimeout(() => resolve('old'), 50))
    const fn2 = () => new Promise<string>(resolve => setTimeout(() => resolve('new'), 50))

    const p1 = run(fn1)
    cancel() // 递增 version，使 p1 过期
    const p2 = run(fn2)

    const r1 = await p1
    const r2 = await p2
    expect(r1).toBeNull() // 旧请求被丢弃
    expect(r2).toBe('new') // 新请求正常返回
  })

  it('run 中函数抛出错误且版本不匹配时应返回 null', async () => {
    const { run, cancel } = useRequestCancel()
    const fn = () => new Promise<string>((_, reject) => setTimeout(() => reject(new Error('err')), 50))

    const p = run(fn)
    cancel() // 递增 version
    const result = await p
    expect(result).toBeNull()
  })

  it('run 中函数抛出错误且版本匹配时应抛出错误', async () => {
    const { run } = useRequestCancel()
    await expect(run(async () => { throw new Error('fail') })).rejects.toThrow('request cancelled or failed')
  })
})
