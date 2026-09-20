/**
 * 遮蔽输入的形状守卫（VC-169 顺带实测出来的缺陷）。
 *
 * 为什么要有这条：`<input password>`（裸写属性）经 Vue 编译会变成 `password:""`，
 * 而 Taro 的小程序模板把它绑成 `password="{{xs.b(i.p12,!1)}}"` —— `xs.b` 只对 undefined 兜底，
 * 空串原样透传 ⇒ 组件拿到的是 `""` 而不是 `true`，遮不遮蔽被交给了微信的布尔属性转换，产物本身不担保。
 * 实测两态产物：裸写时 `dist/v2/pages/auth/index.js` 里是 `password:""`，写成 `:password="true"` 后是 `password:!0`
 * （复跑见 audit-evidence/VC-169/prove-mask-shape.mjs）。
 * 这件事单元用例（happy-dom）看不见、只有真机看得见；所以把形状钉在源码上，让它在 `pnpm test` 这层就红。
 *
 * 范围只管 V2 平行实现面：V1 页面的输入形状不归本卡判。
 */
import { readFileSync, readdirSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

const ROOT = resolve(__dirname)

const collectVue = (dir: string): string[] => readdirSync(dir, { withFileTypes: true }).flatMap((entry) => {
  const path = join(dir, entry.name)
  return entry.isDirectory() ? collectVue(path) : path.endsWith('.vue') ? [path] : []
})

/** 属性名级的"要遮蔽"判定：password / :password / v-bind:password，或 type="password"。 */
function isMaskedIntent(tag: string): boolean {
  return /(?:^|\s)(?::?password|v-bind:password)(?:\s|=|>)/i.test(tag) || /\btype\s*=\s*["']password["']/i.test(tag)
}

const files = collectVue(ROOT)
const inputTags = files.flatMap((file) => [...readFileSync(file, 'utf8').matchAll(/<input\b[^>]*>/gs)].map((m) => ({ file, tag: m[0] })))
const masked = inputTags.filter(({ tag }) => isMaskedIntent(tag))

describe('V2 小程序端遮蔽输入的形状', () => {
  it('分母：确实扫到了 input，且至少找到 3 个需要遮蔽的字段（登录口令 + 当前密码 + 新密码）', () => {
    // 解析不到就判失败，而不是"零命中即通过"——否则这条守卫会在页面被改名/挪走的那天静默变成空转
    expect(inputTags.length, `一个 <input> 都没扫到 ⇒ 扫描根错了（${ROOT}）`).toBeGreaterThan(0)
    expect(masked.length, `只扫到 ${masked.length} 个带 password 的输入框（应有 3 个）`).toBeGreaterThanOrEqual(3)
  })

  it('每个遮蔽输入都必须绑定成布尔 true，不接受裸写属性', () => {
    const offenders = masked
      .filter(({ tag }) => !/:password\s*=\s*"true"/.test(tag))
      .map(({ file, tag }) => `${file.slice(ROOT.length + 1)} → ${tag.replace(/\s+/g, ' ').slice(0, 90)}`)
    expect(offenders, `裸写 password 编译成 password:""，产物里没有 true ⇒ 遮蔽不由产物担保\n${offenders.join('\n')}`).toEqual([])
  })
})
