/**
 * 原生路由参数契约（2026-11-11）。
 *
 * `route-registry.ts` 的 `allowedParams` 不是文档，而是发布校验的硬白名单：
 * 低代码动作带一个不在白名单里的参数，整次跳转会被 `NAV_PARAM_NOT_ALLOWED` 拒掉；
 * 反过来，白名单里放一个宿主页从不读取的参数，就是"后台能配、端上无效果"。
 *
 * 这份测试把注册表与宿主页源码钉在一起：
 *   1. 同一条 miniProgram 路径的所有登记（原生 key + `*-shell`）白名单必须一致；
 *   2. 白名单里的每个键，宿主页必须真的从路由参数里读过；
 *   3. 宿主页读过的每个路由参数键，白名单必须放行。
 *
 * 读取方式认四类真实写法：
 *   - `const params = ...router?.params` / `...useRouter().params`，随后 `params.foo`、`params?.foo`
 *   - `function routeParams() { return ...router?.params }`，随后 `routeParams().foo`
 *   - 箭头函数 `const routerParams = () => ...router?.params`，随后 `routerParams().foo`
 *   - 以参数名为键的提取助手：`prefill('pickupPoint')`，助手体内是 `params[key]`
 * 以及直接链式 `router?.params?.foo` / `useRouter().params?.foo`、`params['foo']`、
 * `const { foo, bar: baz } = params` 解构。
 */
import { existsSync, readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { LOWCODE_PAGE_ROUTES } from '../../../../../packages/api-contract/src/lowcode/route-registry'
import { LOWCODE_NATIVE_ACTIONS } from '../../../../../packages/api-contract/src/lowcode/native-actions'

const LOWCODE_HOST = '/v2/pages/lowcode/index'

/** 路由参数读取器：直接绑定参数的变量、useRouter 实例、返回路由参数的函数。 */
function routeParamReaders(source: string): { vars: string[]; routerVars: string[]; fns: string[] } {
  const vars = new Set<string>()
  const routerVars = new Set<string>()
  const fns = new Set<string>()
  for (const m of source.matchAll(/const\s+([A-Za-z_$][\w$]*)\s*=\s*[^\n]*?(?:router\?\.params|useRouter(?:\?\.)?\(\)[^\n]*?\.params)/g)) {
    vars.add(m[1])
  }
  for (const m of source.matchAll(/const\s+([A-Za-z_$][\w$]*)\s*=\s*useRouter(?:\?\.)?\(\)/g)) {
    routerVars.add(m[1])
  }
  for (const m of source.matchAll(/function\s+([A-Za-z_$][\w$]*)\s*\([^)]*\)[^{]*\{\s*return\s+[^\n]*?router\?\.params/g)) {
    fns.add(m[1])
  }
  for (const m of source.matchAll(/const\s+([A-Za-z_$][\w$]*)\s*=\s*\([^)]*\)[^=]*=>\s*[^\n]*?router\?\.params/g)) {
    fns.add(m[1])
  }
  // 二次绑定：`const params = routerParams()` / `const params = routeParams()` 也是路由参数。
  // 反例（2026-11-12 实测）：`const tab = routerParams().tab` 只是把某个字段取出来，
  // 不是整份参数对象；不加 `(?!\s*\.)` 就会把 `tab` 当成参数对象，随后模板里的
  // `tab.key` / `tab.label` 被误算成"页面读了 key/label 参数"，白名单被迫放行假参数。
  for (const fn of fns) {
    const re = new RegExp(`const\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*${fn}\\(\\)(?!\\s*\\.)`, 'g')
    for (const m of source.matchAll(re)) vars.add(m[1])
  }
  return { vars: [...vars], routerVars: [...routerVars], fns: [...fns] }
}

/** 键名由参数传入的提取助手（如 `prefill('pickupPoint')`），返回值是助手登记的字面键。 */
function helperExtractedKeys(source: string, paramVars: readonly string[]): string[] {
  const helpers: { name: string; param: string }[] = []
  const defs = [
    ...source.matchAll(/const\s+([A-Za-z_$][\w$]*)\s*=\s*\(([^)]*)\)[^=]*=>\s*\{/g),
    ...source.matchAll(/function\s+([A-Za-z_$][\w$]*)\s*\(([^)]*)\)\s*\{/g),
  ]
  for (const m of defs) {
    const name = m[1]
    const param = m[2].split(',')[0]?.split(':')[0]?.trim()
    if (!param || !/^[A-Za-z_$][\w$]*$/.test(param)) continue
    const start = (m.index ?? 0) + m[0].length
    const end = source.indexOf('\n}', start)
    const body = source.slice(start, end === -1 ? start + 1600 : end)
    const readsKey = paramVars.some((v) => new RegExp(`${v}\\s*\\??\\.?\\s*\\[\\s*${param}\\s*\\]`).test(body))
    if (readsKey) helpers.push({ name, param })
  }
  const keys = new Set<string>()
  for (const helper of helpers) {
    const re = new RegExp(`${helper.name}\\s*\\(\\s*['"]([A-Za-z0-9_-]+)['"]\\s*\\)`, 'g')
    for (const m of source.matchAll(re)) keys.add(m[1])
  }
  return [...keys]
}

/** 宿主页真实读取的路由参数键。 */
export function consumedRouteParams(source: string): string[] {
  const { vars, routerVars, fns } = routeParamReaders(source)
  const keys = new Set<string>()
  const readers = [
    ...vars.map((name) => `${name}\\s*\\??\\.\\s*`),
    ...routerVars.map((name) => `${name}\\s*\\??\\.params\\s*\\??\\.\\s*`),
    ...fns.map((name) => `${name}\\(\\)\\s*\\??\\.\\s*`),
  ]
  if (readers.length > 0) {
    const re = new RegExp(`(?:${readers.join('|')})([A-Za-z_$][\\w$]*)`, 'g')
    for (const m of source.matchAll(re)) keys.add(m[1])
  }
  for (const m of source.matchAll(/router\?\.params\s*\??\.\s*([A-Za-z_$][\w$]*)/g)) keys.add(m[1])
  for (const m of source.matchAll(/useRouter(?:\?\.)?\(\)\s*\??\.params\s*\??\.\s*([A-Za-z_$][\w$]*)/g)) keys.add(m[1])
  // `params['foo']` / `params[ 'foo' ]`
  for (const v of vars) {
    const re = new RegExp(`${v}\\s*\\??\\.?\\s*\\[\\s*['"]([A-Za-z0-9_-]+)['"]\\s*\\]`, 'g')
    for (const m of source.matchAll(re)) keys.add(m[1])
  }
  // `const { foo, bar: baz } = params` 解构
  for (const v of vars) {
    const re = new RegExp(`const\\s*\\{([^}]*)\\}\\s*=\\s*${v}`, 'g')
    for (const m of source.matchAll(re)) {
      for (const part of m[1].split(',')) {
        const prop = part.split(':')[0]?.trim()
        if (prop && /^[A-Za-z_$][\w$]*$/.test(prop)) keys.add(prop)
      }
    }
  }
  for (const key of helperExtractedKeys(source, vars)) keys.add(key)
  return [...keys].sort()
}

/** `/v2/pages/foo/index` → `src/v2/pages/foo/index.vue`。 */
function sourcePathOf(miniProgram: string): string {
  return `${process.cwd()}/src${miniProgram.replace(/^\/v2/, '/v2')}.vue`
}

const nativeRoutes = LOWCODE_PAGE_ROUTES.filter(
  (route) => route.miniProgram !== undefined && route.miniProgram !== LOWCODE_HOST
    // `*-slot` 是原生页内部顶部运营位：随宿主页同路径，但不作为导航目标、也不消费路由参数。
    && !route.pageKey.endsWith('-slot'),
)

describe('原生路由 allowedParams 与宿主页真实读参一致', () => {
  it('同路径的所有登记（原生 key + shell）共用同一份白名单', () => {
    for (const route of nativeRoutes) {
      const siblings = nativeRoutes.filter((r) => r.miniProgram === route.miniProgram)
      const shapes = siblings.map((r) => (r.allowedParams ?? []).join(','))
      expect(new Set(shapes).size, `${route.miniProgram} 存在 ${shapes.join(' | ')} 多份白名单`).toBe(1)
    }
  })

  it('白名单与源码读取集合双向相等（多放行=假能力，少放行=跳转被拒）', () => {
    const mismatches: string[] = []
    for (const route of nativeRoutes) {
      const file = sourcePathOf(route.miniProgram!)
      if (!existsSync(file)) {
        mismatches.push(`${route.miniProgram} 没有对应源码 ${file}`)
        continue
      }
      const consumed = consumedRouteParams(readFileSync(file, 'utf8'))
      const allowed = [...(route.allowedParams ?? [])].sort()
      if (consumed.join(',') !== allowed.join(',')) {
        mismatches.push(
          `${route.miniProgram}（${route.pageKey}）白名单 [${allowed.join(', ')}] ≠ 源码读取 [${consumed.join(', ')}]`,
        )
      }
    }
    expect(mismatches, mismatches.join('\n')).toEqual([])
  })

  it('原生动作的参数白名单也必须被目标页真实读取（第二套白名单不得放空炮）', () => {
    const mismatches: string[] = []
    for (const action of LOWCODE_NATIVE_ACTIONS) {
      const file = sourcePathOf(action.path)
      if (!existsSync(file)) {
        mismatches.push(`${action.key}: 目标页源码不存在 ${file}`)
        continue
      }
      const route = nativeRoutes.find((r) => r.miniProgram === action.path)
      if (!route && action.allowedParams.length > 0) {
        // 带参数的动作必须落在低代码路由登记内，否则动作执行器拿不到目标页白名单。
        mismatches.push(`${action.key}: 目标 ${action.path} 未在 route-registry 登记，却声明了参数`)
        continue
      }
      const consumed = new Set(consumedRouteParams(readFileSync(file, 'utf8')))
      const routeAllowed = new Set(route?.allowedParams ?? [])
      for (const key of action.allowedParams) {
        if (!consumed.has(key)) {
          mismatches.push(`${action.key}: 参数 ${key} 目标页从不读取（后台能配、端上无效果）`)
        }
        if (!routeAllowed.has(key)) {
          mismatches.push(`${action.key}: 参数 ${key} 不在 ${route?.pageKey} 路由白名单内（跳转仍会被拒）`)
        }
      }
    }
    expect(mismatches, mismatches.join('\n')).toEqual([])
  })

  it('读取器本身能认出四类真实写法（防止正则退化后整条测试变空跑）', () => {
    const sample = [
      'const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined>',
      'const a = params.listingId ?? params.id',
      'function routeParams() { return (Taro.getCurrentInstance?.().router?.params ?? {}) }',
      'const b = routeParams().targetUserId',
      'const routerParams = (): Record<string, string | undefined> => (Taro.getCurrentInstance?.().router?.params ?? {})',
      'const c = routerParams().role',
      'const d = Taro.useRouter().params?.scope',
      'const router = useRouter()',
      'const e = router.params.activityId',
      'const prefill = (key: string): string => {',
      '  const raw = params[key]',
      '  return typeof raw === "string" ? raw.trim() : ""',
      '}',
      "const f = prefill('pickupPoint')",
      "const g = prefill('tipYuanText')",
      "const h = params['listingId']",
      'const { id: orderId, role } = params',
    ].join('\n')
    expect(consumedRouteParams(sample)).toEqual([
      'activityId', 'id', 'listingId', 'pickupPoint', 'role', 'scope', 'targetUserId', 'tipYuanText',
    ])
  })
})
