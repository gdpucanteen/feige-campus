/**
 * Admin 后台前端工具函数单元测试
 * 覆盖: frontend-helpers.ts 中的表单校验、防抖、提交防护、文件校验、sanitizeForm 等
 */
import { describe, it, expect, vi, beforeEach } from 'vitest'
import {
  useSubmitting,
  useDebounce,
  validatePhone,
  validateEmail,
  validateImageFile,
  validateVideoFile,
  sanitizeForm,
  safeCall,
  confirmDelete,
  setupNetworkMonitor,
} from './frontend-helpers'

// Mock element-plus（safeCall/confirmDelete 内部动态 import）
vi.mock('element-plus', () => ({
  ElMessage: {
    error: vi.fn(),
    success: vi.fn(),
    warning: vi.fn(),
  },
  ElMessageBox: {
    confirm: vi.fn(),
  },
}))

describe('frontend-helpers 工具函数', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
  })

  // ============ useSubmitting ============
  describe('useSubmitting', () => {
    it('初始状态 submitting 应为 false', () => {
      const { submitting } = useSubmitting()
      expect(submitting.value).toBe(false)
    })

    it('withLoading 执行期间 submitting 应为 true', async () => {
      const { submitting, withLoading } = useSubmitting()
      expect(submitting.value).toBe(false)

      const promise = withLoading(async () => {
        expect(submitting.value).toBe(true)
        return 'result'
      })

      const result = await promise
      expect(result).toBe('result')
      expect(submitting.value).toBe(false)
    })

    it('withLoading 执行失败后 submitting 应回到 false', async () => {
      const { submitting, withLoading } = useSubmitting()
      const fn = vi.fn(async () => {
        throw new Error('fail')
      })
      await expect(withLoading(fn)).rejects.toThrow('fail')
      expect(submitting.value).toBe(false)
    })

    it('withLoading 重复调用时应被拦截（返回 undefined）', async () => {
      const { withLoading } = useSubmitting()
      let resolveFn: ((v: string) => void) | null = null
      const slowFn = () => new Promise<string>((resolve) => { resolveFn = resolve })

      const p1 = withLoading(slowFn)
      // 第二次调用应被拦截
      const p2 = withLoading(() => Promise.resolve('second'))
      expect(await p2).toBeUndefined()

      // TS 无法追踪 Promise executor 内的赋值，需类型断言
      ;(resolveFn as unknown as (v: string) => void)('first')
      expect(await p1).toBe('first')
    })
  })

  // ============ useDebounce ============
  describe('useDebounce', () => {
    it('应在延迟后才执行回调', () => {
      const callback = vi.fn()
      const debounced = useDebounce(callback, 300)

      debounced('test')
      expect(callback).not.toHaveBeenCalled()

      vi.advanceTimersByTime(300)
      expect(callback).toHaveBeenCalledWith('test')
    })

    it('连续调用应只执行最后一次', () => {
      const callback = vi.fn()
      const debounced = useDebounce(callback, 300)

      debounced('first')
      debounced('second')
      debounced('third')

      vi.advanceTimersByTime(300)
      expect(callback).toHaveBeenCalledTimes(1)
      expect(callback).toHaveBeenCalledWith('third')
    })

    it('默认延迟应为 300ms', () => {
      const callback = vi.fn()
      const debounced = useDebounce(callback)

      debounced('val')
      vi.advanceTimersByTime(299)
      expect(callback).not.toHaveBeenCalled()
      vi.advanceTimersByTime(1)
      expect(callback).toHaveBeenCalled()
    })
  })

  // ============ validatePhone ============
  describe('validatePhone', () => {
    it('空值应通过校验（可选字段）', () => {
      const callback = vi.fn()
      validatePhone(null, '', callback)
      expect(callback).toHaveBeenCalledWith()
    })

    it('正确的手机号应通过校验', () => {
      const callback = vi.fn()
      validatePhone(null, '13812345678', callback)
      expect(callback).toHaveBeenCalledWith()
    })

    it('非 1 开头的号码应报错', () => {
      const callback = vi.fn()
      validatePhone(null, '23812345678', callback)
      expect(callback).toHaveBeenCalledWith(new Error('请输入正确的手机号格式'))
    })

    it('第二位为 0/1/2 的号码应报错', () => {
      const callback = vi.fn()
      validatePhone(null, '12012345678', callback)
      expect(callback).toHaveBeenCalledWith(new Error('请输入正确的手机号格式'))
    })

    it('位数不足应报错', () => {
      const callback = vi.fn()
      validatePhone(null, '1381234567', callback)
      expect(callback).toHaveBeenCalledWith(new Error('请输入正确的手机号格式'))
    })
  })

  // ============ validateEmail ============
  describe('validateEmail', () => {
    it('空值应通过校验（可选字段）', () => {
      const callback = vi.fn()
      validateEmail(null, '', callback)
      expect(callback).toHaveBeenCalledWith()
    })

    it('正确的邮箱应通过校验', () => {
      const callback = vi.fn()
      validateEmail(null, 'test@example.com', callback)
      expect(callback).toHaveBeenCalledWith()
    })

    it('缺少 @ 应报错', () => {
      const callback = vi.fn()
      validateEmail(null, 'testexample.com', callback)
      expect(callback).toHaveBeenCalledWith(new Error('请输入正确的邮箱格式'))
    })

    it('缺少域名应报错', () => {
      const callback = vi.fn()
      validateEmail(null, 'test@', callback)
      expect(callback).toHaveBeenCalledWith(new Error('请输入正确的邮箱格式'))
    })
  })

  // ============ validateImageFile ============
  describe('validateImageFile', () => {
    it('JPEG 图片应通过校验', () => {
      const file = new File([''], 'test.jpg', { type: 'image/jpeg' })
      expect(validateImageFile(file)).toEqual({ valid: true })
    })

    it('PNG 图片应通过校验', () => {
      const file = new File([''], 'test.png', { type: 'image/png' })
      expect(validateImageFile(file)).toEqual({ valid: true })
    })

    it('WebP 图片应通过校验', () => {
      const file = new File([''], 'test.webp', { type: 'image/webp' })
      expect(validateImageFile(file)).toEqual({ valid: true })
    })

    it('非图片格式应报错', () => {
      const file = new File([''], 'test.txt', { type: 'text/plain' })
      const result = validateImageFile(file)
      expect(result.valid).toBe(false)
      expect(result.error).toContain('JPG/PNG/GIF/WebP/BMP')
    })

    it('超过 50MB 的图片应报错', () => {
      const largeFile = new File([''], 'large.jpg', { type: 'image/jpeg' })
      Object.defineProperty(largeFile, 'size', { value: 51 * 1024 * 1024 })
      const result = validateImageFile(largeFile)
      expect(result.valid).toBe(false)
      expect(result.error).toContain('50MB')
    })
  })

  // ============ validateVideoFile ============
  describe('validateVideoFile', () => {
    it('MP4 视频应通过校验', () => {
      const file = new File([''], 'test.mp4', { type: 'video/mp4' })
      expect(validateVideoFile(file)).toEqual({ valid: true })
    })

    it('非视频格式应报错', () => {
      const file = new File([''], 'test.txt', { type: 'text/plain' })
      const result = validateVideoFile(file)
      expect(result.valid).toBe(false)
      expect(result.error).toContain('MP4/AVI/MOV/WMV')
    })

    it('超过 100MB 的视频应报错', () => {
      const largeFile = new File([''], 'large.mp4', { type: 'video/mp4' })
      Object.defineProperty(largeFile, 'size', { value: 101 * 1024 * 1024 })
      const result = validateVideoFile(largeFile)
      expect(result.valid).toBe(false)
      expect(result.error).toContain('100MB')
    })
  })

  // ============ sanitizeForm ============
  describe('sanitizeForm', () => {
    it('应 trim 字符串字段两端的空格', () => {
      const form = { name: '  张三  ', age: 18, active: true }
      const result = sanitizeForm(form)
      expect(result.name).toBe('张三')
      expect(result.age).toBe(18)
      expect(result.active).toBe(true)
    })

    it('不应修改非字符串字段', () => {
      const form = { count: 0, flag: false, list: [1, 2] }
      const result = sanitizeForm(form)
      expect(result.count).toBe(0)
      expect(result.flag).toBe(false)
      expect(result.list).toEqual([1, 2])
    })

    it('空字符串应保持为空', () => {
      const form = { name: '   ', code: '' }
      const result = sanitizeForm(form)
      expect(result.name).toBe('')
      expect(result.code).toBe('')
    })
  })

  describe('safeCall', () => {
    it('成功时返回真实结果', async () => {
      await expect(safeCall(async () => ({ id: 1 }))).resolves.toEqual({ id: 1 })
    })

    it('失败时返回 fallback 且可关闭 toast', async () => {
      await expect(safeCall(async () => { throw new Error('boom') }, { fallback: 'fallback', showToast: false })).resolves.toBe('fallback')
    })
  })

  describe('confirmDelete', () => {
    it('取消确认时不调用删除函数', async () => {
      const { ElMessageBox } = await import('element-plus')
      vi.mocked(ElMessageBox.confirm).mockRejectedValueOnce(new Error('cancel'))
      const remove = vi.fn()
      await expect(confirmDelete('remove?', remove)).resolves.toBe(false)
      expect(remove).not.toHaveBeenCalled()
    })

    it('确认后删除成功并提示', async () => {
      const { ElMessageBox, ElMessage } = await import('element-plus')
      vi.mocked(ElMessageBox.confirm).mockResolvedValueOnce(undefined)
      const remove = vi.fn().mockResolvedValue(undefined)
      await expect(confirmDelete('remove?', remove, 'removed')).resolves.toBe(true)
      expect(remove).toHaveBeenCalledTimes(1)
      expect(ElMessage.success).toHaveBeenCalledWith('removed')
    })

    it('删除失败时返回 false 并提示错误', async () => {
      const { ElMessageBox, ElMessage } = await import('element-plus')
      vi.mocked(ElMessageBox.confirm).mockResolvedValueOnce(undefined)
      await expect(confirmDelete('remove?', async () => { throw new Error('failed') })).resolves.toBe(false)
      expect(ElMessage.error).toHaveBeenCalledWith('failed')
    })
  })

  it('网络监听器应为 offline/online 注册对应提示，并在清理时摘除', async () => {
    const addEventListener = vi.spyOn(window, 'addEventListener')
    const removeEventListener = vi.spyOn(window, 'removeEventListener')
    const { ElMessage } = await import('element-plus')
    const dispose = setupNetworkMonitor()
    expect(addEventListener).toHaveBeenCalledWith('offline', expect.any(Function))
    expect(addEventListener).toHaveBeenCalledWith('online', expect.any(Function))
    const offline = addEventListener.mock.calls.filter(([name]) => name === 'offline').at(-1)?.[1] as EventListener
    const online = addEventListener.mock.calls.filter(([name]) => name === 'online').at(-1)?.[1] as EventListener
    vi.useRealTimers()
    offline(new Event('offline'))
    online(new Event('online'))
    // 动态 import element-plus 是真实微任务链，假时钟下 await 两次不足以落地
    await vi.waitFor(() => {
      expect(ElMessage.warning).toHaveBeenCalledWith('网络已断开，请检查网络连接')
      expect(ElMessage.success).toHaveBeenCalledWith('网络已恢复')
    })

    dispose()
    expect(removeEventListener).toHaveBeenCalledWith('offline', offline)
    expect(removeEventListener).toHaveBeenCalledWith('online', online)
  })
})
