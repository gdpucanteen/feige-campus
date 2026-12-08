/**
 * 有效权限点的前端单例（V72）。
 *
 * 数据源：GET /api/v2/auth/permissions（内置角色 = 固定集；自定义角色 = 角色键）。
 *
 * 三条边界：
 *  1. 这里只是展示层过滤（菜单/入口显隐），真正的强制在服务端管理端拦截器——
 *     前端缓存被篡改只会少看到东西，不会多拿到数据；
 *  2. 未加载完成（含拉取失败）时按"可见"处理：宁可让后台管理者多点一次 403，
 *     也不能因为 /auth/permissions 抖动把整个侧边栏藏没；
 *  3. 会话内缓存（sessionStorage）：布局每次路由切换都读这份数据，401 刷新后由
 *     登录流程/布局挂载时 reload，不做过期时间——权限变更由重新登录或刷新页面生效。
 */
import { ref } from 'vue'
import { myPermissions } from '../api/auth'

const STORAGE_KEY = 'v2_permission_keys'

const keys = ref<ReadonlySet<string>>(new Set())
const labels = ref<Record<string, string>>({})
const source = ref<'BUILTIN' | 'CUSTOM' | null>(null)
const loaded = ref(false)
let inflight: Promise<void> | null = null

function persist(): void {
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify([...keys.value]))
  } catch {
    // 存不进也不影响本会话的内存态。
  }
}

// 模块初始化即恢复会话内缓存：同一页签刷新（F5）后 SPA 重新引导，模块回到未加载态——
// 若不同步恢复，刷新后到 reloadPermissions 完成前守卫按 fail-open 放行、菜单先全量闪现
// 再收敛；恢复后 reloadPermissions(force=false) 在 loaded=true 下保持 no-op（不再打网络）。
// 登出路径 resetPermissions 会连 sessionStorage 一起清，缓存不会跨账号泄漏到下一个登录。
try {
  const raw = sessionStorage.getItem(STORAGE_KEY)
  const parsed: unknown = raw === null ? null : JSON.parse(raw)
  if (Array.isArray(parsed) && parsed.length > 0) {
    keys.value = new Set(parsed.filter((entry): entry is string => typeof entry === 'string'))
    loaded.value = true
  }
} catch {
  // 损坏的缓存视同没有：保持未加载（fail-open），由 reloadPermissions 兜底。
}

/** 拉取/强刷有效权限；并发调用合并为一次请求。**承诺永不 reject、永不同步抛**——
 * 调用方（路由守卫/页面挂载）不需要为此写防御，失败统一走"未加载 → fail-open"。 */
export function reloadPermissions(force = false): Promise<void> {
  if (!force && loaded.value) return Promise.resolve()
  if (inflight !== null) return inflight
  inflight = Promise.resolve()
    .then(() => myPermissions())
    .then((view) => {
      keys.value = new Set(view.keys)
      labels.value = Object.fromEntries((view.permissions ?? []).map(entry => [entry.key, entry.label]))
      source.value = view.source
      loaded.value = true
      persist()
    })
    .catch(() => {
      // 拉取失败保持"未加载"：菜单按可见渲染，接口 403 由错误页兜底。
    })
    .finally(() => {
      inflight = null
    })
  return inflight
}

/** 会话登出/令牌清理时调用：残留的键集合会让下一个账号看到上一账号的菜单。 */
export function resetPermissions(): void {
  keys.value = new Set()
  labels.value = {}
  source.value = null
  loaded.value = false
  try {
    sessionStorage.removeItem(STORAGE_KEY)
  } catch {
    // 忽略。
  }
}

export function usePermissions() {
  /** 未加载完成时恒 true（见模块注释第 2 条）；key 为 undefined 的菜单项不受 RBAC 管；
   * 数组 = "任一命中即可"（同一页面含多段独立权限时使用，段级显隐仍按各自键）。 */
  function has(permission: string | readonly string[] | undefined): boolean {
    if (permission === undefined) return true
    if (!loaded.value) return true
    // 注意不能用 Array.isArray 收窄 readonly 数组（TS 只认可变 any[]），这里按 string 反向收窄。
    if (typeof permission !== 'string') {
      return permission.some(key => keys.value.has(key))
    }
    return keys.value.has(permission)
  }

  return { keys, labels, source, loaded, has, reloadPermissions, resetPermissions }
}
