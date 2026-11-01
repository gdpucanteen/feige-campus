/**
 * 匿名展示统一口径的单元测试（匿名功能 §4.6「各对应 .spec.ts 同目录共置补测试」）。
 *
 * 覆盖：匿名/实名/脱敏判定、persona 名回落（绝不回落 handle）、头像 key → png 映射
 * （未知 key → null）、canInteract 守卫、authorDisplay 统一出口的两条分支。
 * 文案按定案由调用方传入，这里用固定假文案断言"传什么出什么"。
 */
import { describe, expect, it } from 'vitest'

import type { AuthorSnapshotPublic } from './anonymous-display'
import {
  anonymousAvatarSrcOf,
  anonymousNameOf,
  authorDisplay,
  canInteractWithAuthor,
  isAnonymousAuthor,
} from './anonymous-display'
import { ANON_AVATAR_KEYS, ANON_AVATAR_SRC, anonymousAvatarSrcByKey } from './anonymous-avatars'

const LABELS = {
  anonymousFallbackName: '匿名同学',
  unknownName: '校园同学',
  anonymousFallbackInitial: '匿',
  initialFallback: '同',
}

function author(overrides: Partial<AuthorSnapshotPublic> = {}): AuthorSnapshotPublic {
  return { authorId: 'u-real-1', handle: '真名同学', ...overrides }
}

describe('isAnonymousAuthor：判定只认契约布尔（anonymous/masked）', () => {
  it('anonymous=true 或 masked=true 都按匿名（别名 authorId，不可互动）', () => {
    expect(isAnonymousAuthor(author({ anonymous: true }))).toBe(true)
    expect(isAnonymousAuthor(author({ masked: true }))).toBe(true)
  })

  it('实名/缺席作者为 false；不用 anonymousName 在场性反推', () => {
    expect(isAnonymousAuthor(author())).toBe(false)
    expect(isAnonymousAuthor(undefined)).toBe(false)
    expect(isAnonymousAuthor(null)).toBe(false)
    // 只有 persona 字段而没有 anonymous 标志：不推断为匿名（判定不猜）
    expect(isAnonymousAuthor(author({ anonymousName: '秋天的木' }))).toBe(false)
  })
})

describe('anonymousNameOf：persona 名优先，回落 i18n 文案，绝不回落 handle', () => {
  it('anonymousName 在场：原样透出', () => {
    expect(anonymousNameOf(author({ anonymous: true, anonymousName: '秋天的木' }), LABELS.anonymousFallbackName)).toBe('秋天的木')
  })

  it('persona 缺席（存量数据旧服务端）：回落"匿名同学"，不回落真实 handle', () => {
    expect(anonymousNameOf(author({ anonymous: true }), LABELS.anonymousFallbackName)).toBe('匿名同学')
  })

  it('非匿名作者误用本函数：恒返回回落文案（防 handle 泄漏）', () => {
    expect(anonymousNameOf(author(), LABELS.anonymousFallbackName)).toBe('匿名同学')
    expect(anonymousNameOf(undefined, LABELS.anonymousFallbackName)).toBe('匿名同学')
  })
})

describe('anonymous-avatars：契约 key → 打包内 png', () => {
  it('16 个枚举 key 全部有本地资产且互不重复', () => {
    expect(ANON_AVATAR_KEYS).toHaveLength(16)
    expect(new Set(ANON_AVATAR_KEYS).size).toBe(16)
    for (const key of ANON_AVATAR_KEYS) {
      expect(ANON_AVATAR_SRC[key], `缺少资产: ${key}`).toBeTruthy()
    }
  })

  it('匿名作者带已知 key：映射到对应 png；未知 key/缺席：null（调用方回落字母头像）', () => {
    expect(anonymousAvatarSrcOf(author({ anonymous: true, anonymousAvatar: 'fox' })))
      .toBe(ANON_AVATAR_SRC.fox)
    expect(anonymousAvatarSrcByKey('not-a-real-key')).toBeNull()
    expect(anonymousAvatarSrcByKey(undefined)).toBeNull()
    expect(anonymousAvatarSrcByKey('')).toBeNull()
  })

  it('非匿名作者即使带 anonymousAvatar 也不出卡通图（判定不猜）', () => {
    expect(anonymousAvatarSrcOf(author({ anonymousAvatar: 'fox' }))).toBeNull()
  })
})

describe('canInteractWithAuthor：匿名/masked 不提供主页/关注/私信入口', () => {
  it('实名作者按 authorId 在场判定', () => {
    expect(canInteractWithAuthor(author())).toBe(true)
    expect(canInteractWithAuthor(author({ authorId: '' }))).toBe(false)
    expect(canInteractWithAuthor(undefined)).toBe(false)
  })

  it('匿名/masked 作者一律 false（authorId 是别名）', () => {
    expect(canInteractWithAuthor(author({ anonymous: true, authorId: 'alias-1' }))).toBe(false)
    expect(canInteractWithAuthor(author({ masked: true }))).toBe(false)
  })
})

describe('authorDisplay：作者行统一出口', () => {
  it('匿名 + persona：persona 名 + 卡通头像 + canInteract=false', () => {
    const display = authorDisplay(author({ anonymous: true, anonymousName: '秋天的木', anonymousAvatar: 'panda' }), LABELS)
    expect(display).toMatchObject({ name: '秋天的木', isAnonymous: true, canInteract: false })
    expect(display.avatarSrc).toBe(ANON_AVATAR_SRC.panda)
  })

  it('匿名无 persona/头像：回落"匿名同学"+"匿"，绝不出现 handle', () => {
    const display = authorDisplay(author({ anonymous: true, handle: '真名同学' }), LABELS)
    expect(display.name).toBe('匿名同学')
    expect(display.avatarSrc).toBeNull()
    expect(display.initial).toBe('匿')
    expect(JSON.stringify(display)).not.toContain('真名同学')
  })

  it('实名作者：handle 名 + avatarUrl 优先，无图回落首字母大写', () => {
    expect(authorDisplay(author({ avatarUrl: 'https://cdn.example/a.png' }), LABELS)).toMatchObject({
      name: '真名同学', avatarSrc: 'https://cdn.example/a.png', isAnonymous: false, canInteract: true,
    })
    const noAvatar = authorDisplay(author(), LABELS)
    expect(noAvatar).toMatchObject({ name: '真名同学', avatarSrc: null, initial: '真', isAnonymous: false, canInteract: true })
  })

  it('实名作者缺 handle：占位名 + 首字母兜底', () => {
    expect(authorDisplay(author({ handle: undefined }), LABELS)).toMatchObject({ name: '校园同学', initial: '同' })
  })

  it('作者缺席（注销/读不到）：匿名回落文案且不可互动，但不标 isAnonymous（缺席 ≠ 匿名，不出角标）', () => {
    const gone = authorDisplay(undefined, LABELS)
    expect(gone).toMatchObject({
      name: '匿名同学', initial: '匿', avatarSrc: null, isAnonymous: false, canInteract: false,
    })
    expect(authorDisplay(null, LABELS)).toMatchObject({ name: '匿名同学', canInteract: false })
  })
})
