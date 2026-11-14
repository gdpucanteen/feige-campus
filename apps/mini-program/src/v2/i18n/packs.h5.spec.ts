/**
 * H5 语言包按需加载的契约测试。
 *
 * 目的不是测体积（体积由构建产物实测），而是钉住三件运行时必须成立的事：
 *  1. H5 口径**只静态中文**（否则首屏又会退回 4 语 614KB）；
 *  2. 非中文语言包能被 `loadPack` 按需取到，且返回 `{ mini }` 根对象（与 t() 的取值形状一致）；
 *  3. 未知语言返回 null，调用方可以安全回退 zh-CN，不会拿到 undefined 去渲染。
 */
import { describe, expect, it } from 'vitest'
import { loadPack, STATIC_PACKS } from './packs.h5'

type PackRoot = { mini?: { tasks?: { emptyTitle?: string } } }

describe('H5 语言包按需加载', () => {
  it('静态包只有 zh-CN', () => {
    expect(Object.keys(STATIC_PACKS)).toEqual(['zh-CN'])
  })

  it('en-US 按需可加载，且是 { mini } 根对象', async () => {
    const pack = (await loadPack('en-US')) as PackRoot
    expect(pack?.mini?.tasks?.emptyTitle).toBe('No tasks right now')
  })

  it('zh-TW 与 ja-JP 同样可加载', async () => {
    expect(((await loadPack('zh-TW')) as PackRoot)?.mini?.tasks?.emptyTitle).toBe('暫時沒有任務')
    expect(((await loadPack('ja-JP')) as PackRoot)?.mini?.tasks?.emptyTitle).toBe('タスクはまだありません')
  })

  it('未知语言返回 null（调用方回退中文）', async () => {
    expect(await loadPack('fr-FR')).toBeNull()
  })
})
