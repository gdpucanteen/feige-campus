/**
 * useToast composable 单元测试
 * 覆盖 toast 队列管理、类型、自动消失
 * 注意：toasts 数组是模块级共享状态，需在 beforeEach 中清理
 */
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { useToast } from './useToast'

describe('useToast', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    // 直接清空模块级 toasts 数组（避免在 fake timers 下触发 removeToast 的 setTimeout）
    const { toasts } = useToast()
    toasts.splice(0, toasts.length)
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('初始状态 toasts 应为空', () => {
    const { toasts } = useToast()
    expect(toasts).toHaveLength(0)
  })

  it('success 应添加一条 success 类型 toast', () => {
    const { toasts, success } = useToast()
    success('操作成功', 0) // 不自动消失
    expect(toasts).toHaveLength(1)
    expect(toasts[0].type).toBe('success')
    expect(toasts[0].message).toBe('操作成功')
  })

  it('error 应添加一条 error 类型 toast', () => {
    const { toasts, error } = useToast()
    error('操作失败', 0)
    expect(toasts[0].type).toBe('error')
  })

  it('warning 应添加一条 warning 类型 toast', () => {
    const { toasts, warning } = useToast()
    warning('警告信息', 0)
    expect(toasts[0].type).toBe('warning')
  })

  it('info 应添加一条 info 类型 toast', () => {
    const { toasts, info } = useToast()
    info('提示信息', 0)
    expect(toasts[0].type).toBe('info')
  })

  it('toast 应在 duration 后自动移除', () => {
    const { toasts, success } = useToast()
    success('测试', 1000)
    expect(toasts).toHaveLength(1)
    vi.advanceTimersByTime(1000) // 触发 removeToast
    expect(toasts[0].visible).toBe(false)
    vi.advanceTimersByTime(300) // 等待动画
    expect(toasts).toHaveLength(0)
  })

  it('duration 为 0 时不应自动消失', () => {
    const { toasts, success } = useToast()
    success('持久toast', 0)
    vi.advanceTimersByTime(10000)
    expect(toasts).toHaveLength(1)
  })

  it('超过最大显示数时移除最旧的', () => {
    const { toasts, success } = useToast()
    success('t1', 0)
    success('t2', 0)
    success('t3', 0)
    success('t4', 0)
    expect(toasts).toHaveLength(3) // MAX_VISIBLE = 3
    expect(toasts[0].message).toBe('t2') // t1 被移除
  })

  it('remove 应手动移除指定 toast', () => {
    const { toasts, success, remove } = useToast()
    const id = success('测试', 0)
    remove(id)
    vi.advanceTimersByTime(300)
    expect(toasts).toHaveLength(0)
  })

  it('typeIcons 应包含四种类型的图标', () => {
    const { typeIcons } = useToast()
    expect(typeIcons.success).toBe('✓')
    expect(typeIcons.error).toBe('✕')
    expect(typeIcons.warning).toBe('⚠')
    expect(typeIcons.info).toBe('ℹ')
  })

  it('typeColors 应包含四种类型的颜色', () => {
    const { typeColors } = useToast()
    expect(typeColors.success).toBeTruthy()
    expect(typeColors.error).toBeTruthy()
    expect(typeColors.warning).toBeTruthy()
    expect(typeColors.info).toBeTruthy()
  })
})
