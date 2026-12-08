/**
 * 前端通用工具库（opt-in 备用工具，诚实口径）：
 *  - 本文件只是把 C2/H7/H13/H14/H15/M1/M4/M6/M11 等审计条目对应的**通用能力**导出备用，
 *    并不表示那些审计发现已被修复——除 `setupNetworkMonitor` 已在 App.vue 接线外，
 *    其余导出目前**没有任何视图/页面采用**，各审计发现的真实修复状态以各自页面的实际
 *    实现与对应测试为准，不要引用本文件头部来证明"已修复"。
 */
import { ref, type Ref } from 'vue'
import i18n from '@feige/i18n'

// ============ C2: 统一错误处理 ============

/**
 * 安全执行异步操作，捕获异常并显示错误提示
 * 修复 C2: 全局60+处静默吞异常 catch {}
 */
export async function safeCall<T>(
  fn: () => Promise<T>,
  options: {
    errorMsg?: string
    showToast?: boolean
    fallback?: T
  } = {}
): Promise<T | undefined> {
  try {
    return await fn()
  } catch (err) {
    console.error(options.errorMsg || '操作失败:', err)
    if (options.showToast !== false) {
      // 动态导入避免循环依赖
      import('element-plus').then(({ ElMessage }) => {
        const msg = err instanceof Error ? err.message : (options.errorMsg || '操作失败')
        ElMessage.error(msg)
      }).catch(() => { /* element-plus 加载失败，忽略 */ })
    }
    return options.fallback
  }
}

// ============ H7/M4: 提交防抖 ============

/**
 * 提交按钮loading状态管理 + 防重复提交
 * 修复 H7: 无 :loading 防护→可重复提交
 * 修复 M4: 表单提交按钮无防抖
 */
export function useSubmitting(): {
  submitting: Ref<boolean>
  withLoading: <T>(fn: () => Promise<T>) => Promise<T | undefined>
} {
  const submitting = ref(false)
  const withLoading = async <T>(fn: () => Promise<T>): Promise<T | undefined> => {
    if (submitting.value) return undefined
    submitting.value = true
    try {
      return await fn()
    } finally {
      submitting.value = false
    }
  }
  return { submitting, withLoading }
}

// ============ H14: 搜索防抖 ============

/**
 * 搜索防抖 Hook
 * 修复 H14: 搜索框无防抖，每次按键都发请求
 */
export function useDebounce<T>(callback: (value: T) => void, delay = 300) {
  let timer: ReturnType<typeof setTimeout> | null = null
  return (value: T) => {
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => callback(value), delay)
  }
}

// ============ H13: 表单校验 ============

/**
 * 手机号格式校验
 * 修复 H13: 手机号无格式校验
 */
export function validatePhone(rule: unknown, value: string, callback: (err?: Error) => void) {
  if (!value) return callback()
  const phoneRegex = /^1[3-9]\d{9}$/
  if (!phoneRegex.test(value)) {
    callback(new Error('请输入正确的手机号格式'))
  } else {
    callback()
  }
}

/**
 * 邮箱格式校验
 * 修复 H13: 邮箱无格式校验
 */
export function validateEmail(rule: unknown, value: string, callback: (err?: Error) => void) {
  if (!value) return callback()
  const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
  if (!emailRegex.test(value)) {
    callback(new Error('请输入正确的邮箱格式'))
  } else {
    callback()
  }
}

// ============ H15: 文件上传校验 ============

const ALLOWED_IMAGE_TYPES = ['image/jpeg', 'image/png', 'image/gif', 'image/webp', 'image/bmp']
const ALLOWED_VIDEO_TYPES = ['video/mp4', 'video/avi', 'video/quicktime', 'video/x-ms-wmv']
const MAX_IMAGE_SIZE = 50 * 1024 * 1024 // 50MB
const MAX_VIDEO_SIZE = 100 * 1024 * 1024 // 100MB

/**
 * 图片上传前校验
 * 修复 H15: 图片上传无文件类型/大小前端校验
 */
export function validateImageFile(file: File): { valid: boolean; error?: string } {
  if (!ALLOWED_IMAGE_TYPES.includes(file.type)) {
    return { valid: false, error: '只支持 JPG/PNG/GIF/WebP/BMP 格式' }
  }
  if (file.size > MAX_IMAGE_SIZE) {
    return { valid: false, error: '图片大小不能超过 50MB' }
  }
  return { valid: true }
}

/**
 * 视频上传前校验
 * 修复 H15: 视频上传无文件类型/大小前端校验
 */
export function validateVideoFile(file: File): { valid: boolean; error?: string } {
  if (!ALLOWED_VIDEO_TYPES.includes(file.type)) {
    return { valid: false, error: '只支持 MP4/AVI/MOV/WMV 格式' }
  }
  if (file.size > MAX_VIDEO_SIZE) {
    return { valid: false, error: '视频大小不能超过 100MB' }
  }
  return { valid: true }
}

// ============ RISK-003: XSS 防护 ============

/**
 * HTML 转义工具函数 — 将用户输入安全地嵌入纯文本上下文
 * 修复 RISK-003: 管理后台多处 ElMessageBox.confirm 拼接用户输入（如昵称、标题），
 * 虽然默认不渲染 HTML，但作为深度防御措施，统一对用户输入进行转义。
 */
export function escapeHtml(str: unknown): string {
  if (str === null || str === undefined) return ''
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

// ============ M11: 表单预处理 ============

/**
 * 表单提交前 trim/sanitize
 * 修复 M11: 表单提交前无 trim/sanitize
 */
export function sanitizeForm<T extends Record<string, unknown>>(form: T): T {
  const result = { ...form }
  for (const key in result) {
    if (typeof result[key] === 'string') {
      (result[key] as string) = (result[key] as string).trim()
    }
  }
  return result
}

// ============ M6: 网络状态监听 ============

/** `i18n.global.t` 是 Composer/Legacy 联合重载，TS 判不可调用，按 errors.ts 的口径先收窄 */
type TranslateFn = (key: string) => string
const translate = i18n.global.t as unknown as TranslateFn

/**
 * 网络断开提示
 * 修复 M6: network断开无提示→用户干等
 */
export function setupNetworkMonitor(): () => void {
  const onOffline = () => {
    import('element-plus').then(({ ElMessage }) => {
      ElMessage.warning(translate('admin.v2.common.networkOffline'))
    }).catch(() => { /* element-plus 加载失败，忽略 */ })
  }
  const onOnline = () => {
    import('element-plus').then(({ ElMessage }) => {
      ElMessage.success(translate('admin.v2.common.networkOnline'))
    }).catch(() => { /* element-plus 加载失败，忽略 */ })
  }
  window.addEventListener('offline', onOffline)
  window.addEventListener('online', onOnline)
  // 根组件卸载 / HMR 重建时摘掉监听：不返回清理句柄的话，监听会指向上一次闭包并叠加
  return () => {
    window.removeEventListener('offline', onOffline)
    window.removeEventListener('online', onOnline)
  }
}

// ============ M1: 删除确认 ============

/**
 * 安全的删除确认操作
 * 修复 M1: 删除确认catch统一处理取消和失败
 * 修复 C8/C9: 分清"取消"和"API失败"两条路径
 */
export async function confirmDelete(
  message: string,
  deleteFn: () => Promise<void>,
  successMsg = '删除成功'
): Promise<boolean> {
  const { ElMessageBox, ElMessage } = await import('element-plus')
  try {
    await ElMessageBox.confirm(message, '确认删除', {
      type: 'warning',
      confirmButtonText: '确定删除',
      cancelButtonText: '取消'
    })
  } catch {
    // 用户点击了"取消"，不是错误
    return false
  }
  // 用户确认了删除
  try {
    await deleteFn()
    ElMessage.success(successMsg)
    return true
  } catch (err) {
    console.error('删除失败:', err)
    const msg = err instanceof Error ? err.message : '删除失败'
    ElMessage.error(msg)
    return false
  }
}
