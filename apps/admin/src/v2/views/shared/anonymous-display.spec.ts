/**
 * 匿名 persona 展示映射的钉子。
 *
 * 契约把头像限定成 16 键枚举并要求"按 key 映射本地资产，不得自选/不得伪造"：
 * 这里钉住三件事——16 键都有图、域外 key 不编图、persona 缺席时回退兜底而不是空串。
 */
import { describe, expect, it } from 'vitest'
import { ANON_AVATAR_KEYS, anonNameOr, anonymousAvatarSrc, isAnonAuthor } from './anonymous-display'

describe('anonymousAvatarSrc：16 键穷举映射', () => {
  it('契约 16 键一键不漏、各有本地资产，且互不相同（不许两枚 key 共用一张图）', () => {
    expect(ANON_AVATAR_KEYS).toHaveLength(16)
    const sources = ANON_AVATAR_KEYS.map((key) => anonymousAvatarSrc(key))
    for (const [index, src] of sources.entries()) {
      expect(src, `key=${ANON_AVATAR_KEYS[index]}`).toEqual(expect.any(String))
      expect(src).not.toBe('')
      // 资产名与 key 同名（apps/admin/src/v2/assets/anon/<key>.png）
      expect(src).toContain(ANON_AVATAR_KEYS[index])
    }
    expect(new Set(sources).size).toBe(16)
  })

  it('域外 key / 空串 / 缺席一律 null——不拼一个 404 的 src', () => {
    expect(anonymousAvatarSrc('unicorn')).toBeNull()
    expect(anonymousAvatarSrc('Fox')).toBeNull()
    expect(anonymousAvatarSrc('')).toBeNull()
    expect(anonymousAvatarSrc(undefined)).toBeNull()
    expect(anonymousAvatarSrc(null)).toBeNull()
  })
})

describe('isAnonAuthor：masked / anonymous / anonymousName 三种形状共用一个谓词', () => {
  it('详情作者 masked=true 即匿名；masked=false 且无 persona 则不是', () => {
    expect(isAnonAuthor({ masked: true })).toBe(true)
    expect(isAnonAuthor({ masked: false })).toBe(false)
  })

  it('列表快照带 anonymousName 即匿名（揭示前即可见 persona）', () => {
    expect(isAnonAuthor({ masked: false, anonymousName: '秋天的木' })).toBe(true)
  })

  it('评论行只有 anonymous 布尔标志也算匿名', () => {
    expect(isAnonAuthor({ anonymous: true })).toBe(true)
    expect(isAnonAuthor({ anonymous: false })).toBe(false)
  })

  it('作者缺席恒 false（不猜）', () => {
    expect(isAnonAuthor(undefined)).toBe(false)
    expect(isAnonAuthor(null)).toBe(false)
    expect(isAnonAuthor({})).toBe(false)
  })
})

describe('anonNameOr：persona 昵称在场才用，否则回退兜底文案', () => {
  it('persona 在场直接返回', () => {
    expect(anonNameOr({ anonymousName: '秋天的木' }, '匿名用户')).toBe('秋天的木')
  })

  it('缺席 / 空白 / null 一律回退兜底，不返回空串', () => {
    expect(anonNameOr({}, '匿名用户')).toBe('匿名用户')
    expect(anonNameOr({ anonymousName: '   ' }, '匿名用户')).toBe('匿名用户')
    expect(anonNameOr({ anonymousName: null }, '匿名用户')).toBe('匿名用户')
    expect(anonNameOr(undefined, '匿名用户')).toBe('匿名用户')
  })
})
