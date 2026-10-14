/**
 * 全端一致性棘轮（F3 §5.1 第 8 条：内容被删除/隐藏/限制访问/裁决后，各面显示一致）。
 *
 * 这一类要求的共同点是「同一件事只能有一处定义」——详情路径、认证引导文案，
 * 一旦被抄成第二份，"一致"就只是当下的巧合：改口径时漏改一处，用户就在某个面
 * 看到与其它面不同的东西，而且**不报错**。把这种漂移写成判据，比写在注释里可靠。
 *
 * 扫描范围：src/v2 全树（跳过 *.spec.ts 自身与持有针的常量定义文件）。
 */
import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join, sep } from 'node:path'
import { describe, expect, it } from 'vitest'

/** src/v2 根：vitest 的工作目录即 apps/mini-program（import.meta.url 转换后不是 file: URL，故用 cwd）。 */
const V2_ROOT = join(process.cwd(), 'src', 'v2')

/** 持有针的字面量定义点：它们本来就该包含这段文本。 */
const DEFINITION_FILES = new Set(['pages/shared/content-status.ts', 'pages/shared/page-utils.ts'])

/** 递归收集 src/v2 下的 .ts/.vue 源码，跳过用例自身与定义点。 */
function collectSources(dir: string, acc: string[] = []): string[] {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) {
      collectSources(full, acc)
      continue
    }
    if (!/\.(ts|vue)$/.test(entry.name)) continue
    if (entry.name.endsWith('.spec.ts')) continue
    const relative = full.slice(V2_ROOT.length + 1).split(sep).join('/')
    if (DEFINITION_FILES.has(relative)) continue
    acc.push(full)
  }
  return acc
}

/** 扫一遍全树，返回含针的文件（相对 src/v2 的路径，正斜杠）。 */
function filesContaining(needle: string): string[] {
  // 先确认扫描根真的存在、且真扫到了东西：扫了空目录的话 [] 会假绿。
  expect(existsSync(V2_ROOT)).toBe(true)
  const sources = collectSources(V2_ROOT)
  expect(sources.length).toBeGreaterThan(50)
  return sources
    .filter((file) => readFileSync(file, 'utf-8').includes(needle))
    .map((file) => file.slice(V2_ROOT.length + 1).split(sep).join('/'))
}

describe('v2 全端一致性棘轮', () => {
  it('内容详情路径只有一处构造：除 contentDetailPath 外无人再拼串', () => {
    // 2026-10-15 一次归一 14 处（feed / 详情 / 话题流 / 搜索 / 收藏 / 通知面板）。
    expect(filesContaining('/v2/pages/content-detail/index?id=')).toEqual([])
  })

  it('学生认证引导文案只有一处字面量：各面引用 STUDENT_VERIFY_GUIDE_TEXT', () => {
    // 四处列表（feed / 话题流 / 搜索 / 个人主页）此前各写一遍同一句话，
    // 话题流那份还是硬编码副本——改口径时它会被漏掉。
    expect(filesContaining('完成学生认证后可查看')).toEqual([])
  })

  it('登录引导的动作键只有一处字面量：各面引用 SIGN_IN_ACTION_TEXT', () => {
    // 此前错误相位组件与提交类失败出口各写一遍同三个字（都跳认证页，语义完全相同）。
    // 这是"唯一构造点"第三例（前两例：详情路径 14 处手拼、学生认证陈述句 4 处副本）。
    expect(filesContaining('去登录')).toEqual([])
  })

  it('学生认证动作键的待收口清单：只剩详情页受限按钮一处', () => {
    // 这一条与上面两条**性质不同**，别照抄：上面断言"零命中"，这条断言的是一个
    // **只允许变空的清单**。详情页第 28 行的页面级受限按钮（accessGranted=false）仍写
    // 字面量，而该文件此刻正被并行会话持写（mtime 仍在推进），本轮不动它。
    //
    // 清单的语义是"欠账"，不是"豁免"：此刻恰好命中这 1 处 = 绿；一旦谁在**别处**再抄
    // 一份同类文案 ⇒ 数组变长 ⇒ 立刻红（漂移被抓住）；一旦详情页也改用常量 ⇒ 数组变空
    // ⇒ 也红。后者是**收口提醒**：那时请把这条断言从"清单"升级成上面那样的零命中。
    expect(filesContaining('去完成学生认证')).toEqual(['pages/content-detail/index.vue'])
  })
})
