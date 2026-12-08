/**
 * 皮肤注册表用例：三件事必须成立——
 * 1) 默认皮肤不覆盖任何令牌（页面仍吃基线，行为零变化）；
 * 2) 令牌能按 weapp(rpx)/H5(px) 正确渲染，且深浅两套确实不同；
 * 3) 每套皮肤的关键文字/底色对比度 ≥ 4.5:1（含 rgba 叠在卡面上的合成计算）。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { taro } = vi.hoisted(() => ({
  taro: {
    getStorageSync: vi.fn(() => ''),
    setStorageSync: vi.fn(),
  },
}))
vi.mock('@tarojs/taro', () => ({ default: taro }))

import {
  SKINS,
  SKIN_PALETTES,
  SKIN_PALETTE_STORAGE_KEY,
  SKIN_STORAGE_KEY,
  isSkinId,
  isSkinPaletteId,
  readStoredSkin,
  readStoredSkinPalette,
  readStoredSkinPreference,
  resolvePalette,
  skinDeclarations,
  skinTokens,
} from './ui-skins'

type Rgba = { r: number; g: number; b: number; a: number }

function parseColor(value: string): Rgba | null {
  if (value.startsWith('#')) {
    let hex = value.slice(1)
    if (hex.length === 3) hex = hex.split('').map((c) => c + c).join('')
    return {
      r: parseInt(hex.slice(0, 2), 16),
      g: parseInt(hex.slice(2, 4), 16),
      b: parseInt(hex.slice(4, 6), 16),
      a: 1,
    }
  }
  const match = value.match(/rgba?\(([^)]+)\)/)
  if (!match) return null
  const [r, g, b, a] = match[1].split(',').map((part) => parseFloat(part.trim()))
  return { r, g, b, a: a === undefined ? 1 : a }
}

function composite(fg: Rgba, bg: Rgba): Rgba {
  return {
    r: fg.r * fg.a + bg.r * (1 - fg.a),
    g: fg.g * fg.a + bg.g * (1 - fg.a),
    b: fg.b * fg.a + bg.b * (1 - fg.a),
    a: 1,
  }
}

function luminance(color: Rgba): number {
  const channel = (v: number) => {
    const n = v / 255
    return n <= 0.03928 ? n / 12.92 : Math.pow((n + 0.055) / 1.055, 2.4)
  }
  return 0.2126 * channel(color.r) + 0.7152 * channel(color.g) + 0.0722 * channel(color.b)
}

function contrast(foreground: string, background: string, surface: string): number {
  const fg = parseColor(foreground)
  const bgRaw = parseColor(background)
  const surf = parseColor(surface)
  if (!fg || !bgRaw || !surf) throw new Error(`无法解析颜色：${foreground} / ${background}`)
  const bg = bgRaw.a < 1 ? composite(bgRaw, surf) : bgRaw
  const text = fg.a < 1 ? composite(fg, bg) : fg
  const l1 = luminance(text)
  const l2 = luminance(bg)
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05)
}

const KEY_PAIRS: Array<[string, string]> = [
  ['text', 'bg'],
  ['textSecondary', 'surface'],
  ['textSecondary', 'surfaceMuted'],
  ['textTertiary', 'bg'],
  ['primary', 'bg'],
  ['primary', 'surface'],
  ['primary', 'primarySoft'],
  ['onCta', 'cta'],
  ['onDanger', 'dangerSolid'],
  ['btnText', 'btnBg'],
  ['successText', 'successBg'],
  ['dangerText', 'dangerBg'],
  ['infoText', 'infoBg'],
  // 警告色是单档（既做图标也做文字），必须自己在软底上达标
  ['warning', 'warningBg'],
]

/** 标签实际用的是 12% 品牌色底（.feige-tag--gold / success / danger / info），
    不是 successBg 这类实色令牌，所以按"该皮肤自己的语义色 × 12% 叠在卡面"再算一遍。 */
function tagTintPairs(tokens: Record<string, string>): Array<[string, string]> {
  const tintOf = (token: string): string => {
    const color = parseColor(tokens[token])
    if (!color) throw new Error(`无法解析令牌 ${token}：${tokens[token]}`)
    return `rgba(${color.r}, ${color.g}, ${color.b}, 0.12)`
  }
  return [
    ['gold', tintOf('gold')],
    ['successText', tintOf('success')],
    ['dangerText', tintOf('danger')],
    ['infoText', tintOf('info')],
  ]
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('皮肤注册表', () => {
  it('默认经典黑白不覆盖任何令牌（避免动到既有页面）', () => {
    expect(SKINS[0].id).toBe('threads')
    expect(skinTokens('threads', false)).toEqual({})
    expect(skinTokens('threads', true)).toEqual({})
    expect(skinDeclarations('threads', false, 'rpx')).toBe('')
  })

  it('每套皮肤都同时给出浅色与深色两套令牌', () => {
    for (const skin of SKINS) {
      if (skin.id === 'threads') continue
      expect(Object.keys(skin.light).length).toBeGreaterThan(30)
      expect(Object.keys(skin.dark).length).toBeGreaterThan(30)
      expect(skin.labelKey.startsWith('mini.settings.')).toBe(true)
      for (const key of Object.keys(skin.light)) expect(skin.dark[key]).toBeTruthy()
    }
  })

  it('weapp 下发 rpx、H5 折算 px，且深色取另一套值', () => {
    const light = skinDeclarations('sunny', false, 'rpx')
    expect(light).toContain('--feige-bg: #FFF7DE')
    expect(light).toContain('--feige-card-radius: 32rpx')
    expect(light).toContain('--feige-primary: #9A5B00')

    const dark = skinDeclarations('sunny', true, 'rpx')
    expect(dark).toContain('--feige-bg: #171207')
    expect(dark).not.toBe(light)

    const h5 = skinDeclarations('sunny', false, 'px')
    expect(h5).toContain('--feige-card-radius: 16px')
    // 复合值里的内嵌 rpx 也要折算，否则整条 box-shadow 在浏览器里非法
    expect(h5).toContain('--feige-shadow-soft: 0 3px 9px rgba(160, 110, 0, 0.10)')
  })

  it('存储读取只接受已知皮肤，其余回落默认', () => {
    taro.getStorageSync.mockReturnValue('mint')
    expect(readStoredSkin()).toBe('mint')
    expect(readStoredSkinPreference()).toBe('mint')
    taro.getStorageSync.mockReturnValue('neon')
    expect(readStoredSkin()).toBe('threads')
    expect(readStoredSkinPreference()).toBeNull()
    taro.getStorageSync.mockReturnValue('')
    expect(readStoredSkin()).toBe('threads')
    // 没选过 ≠ 选了经典黑白：必须给后台默认皮肤留出兜底空间
    expect(readStoredSkinPreference()).toBeNull()
    expect(isSkinId('sunny')).toBe(true)
    expect(isSkinId('nope')).toBe(false)
    expect(SKIN_STORAGE_KEY).toBe('feige-ui-skin')
  })

  it.each(
    SKINS.filter((skin) => skin.id !== 'threads').flatMap((skin) =>
      (['light', 'dark'] as const).map((mode) => [skin.id, mode] as const),
    ),
  )('%s / %s 关键文字与底色对比度 ≥ 4.5:1', (id, mode) => {
    const tokens = skinTokens(id, mode === 'dark')
    const surface = tokens.surface ?? tokens.bg
    for (const [foreground, background] of [...KEY_PAIRS, ...tagTintPairs(tokens)]) {
      if (!tokens[foreground]) throw new Error(`${id}/${mode} 缺少令牌：${foreground}`)
      const value = contrast(tokens[foreground], tokens[background] ?? background, surface)
      expect(value, `${id}/${mode} ${foreground} on ${background}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  /**
   * 状态色跟皮肤（2026-12-01）：以前四套浅色皮肤的成功/危险/提示色逐字相同、软底都是
   * 同一块 #E8F7EE/#FFF0F0，于是明亮黄的奶油底上会嵌一块"外来的白"。
   * 现在皮肤只给色相，软底与文字色按各自页底推导，这条用例钉住"真的不一样了"。
   */
  it('状态色由皮肤自己的页底推导：软底不再跨皮肤雷同', () => {
    const sunny = skinTokens('sunny', false)
    const ocean = skinTokens('ocean', false)
    const mint = skinTokens('mint', false)

    for (const skin of [sunny, ocean, mint]) {
      expect(skin.successText).toMatch(/^#[0-9A-F]{6}$/i)
      expect(skin.dangerText).toMatch(/^#[0-9A-F]{6}$/i)
    }
    // 三套皮肤的软底两两不同（各自由自己的页底 + 语义色合成）
    expect(new Set([sunny.successBg, ocean.successBg, mint.successBg]).size).toBe(3)
    expect(new Set([sunny.dangerBg, ocean.dangerBg, mint.dangerBg]).size).toBe(3)
    // 黄皮的软底必须是暖的：红色分量高于蓝绿
    const sunnyDanger = parseColor(sunny.dangerBg)!
    expect(sunnyDanger.r).toBeGreaterThan(sunnyDanger.b)
  })

  it('每套皮肤自带完整状态色，不靠基线兜底', () => {
    const SEMANTIC_KEYS = [
      'success', 'successText', 'successBg',
      'warning', 'warningBg',
      'danger', 'dangerText', 'dangerSolid', 'dangerBg',
      'info', 'infoText', 'infoBg',
      'gold', 'unread', 'onDanger',
    ]
    for (const skin of SKINS) {
      if (skin.id === 'threads') continue
      for (const mode of ['light', 'dark'] as const) {
        const tokens = skinTokens(skin.id, mode === 'dark')
        for (const key of SEMANTIC_KEYS) {
          expect(tokens[key], `${skin.id}/${mode} 缺少状态色 ${key}`).toBeTruthy()
        }
        // 图标档只需在页底上可分（≥3:1），不承担文字职责
        const surface = tokens.surface ?? tokens.bg
        for (const key of ['success', 'danger', 'info']) {
          expect(contrast(tokens[key], tokens.bg, surface), `${skin.id}/${mode} ${key} on bg`)
            .toBeGreaterThanOrEqual(3)
        }
      }
    }
  })
})

describe('配色（叠在皮肤上的第三条轴）', () => {
  const WITH_PALETTE = SKINS.filter((skin) => skin.id !== 'threads')

  it('honey = 跟随主题，不覆盖任何令牌，与加配色前完全一致', () => {
    expect(SKIN_PALETTES[0].id).toBe('honey')
    expect(SKIN_PALETTES[0].light).toEqual({})
    expect(skinTokens('sunny', false, 'honey')).toEqual(skinTokens('sunny', false))
    expect(skinTokens('sunny', false, null)).toEqual(skinTokens('sunny', false))
    expect(skinDeclarations('sunny', false, 'rpx', 'honey'))
      .toBe(skinDeclarations('sunny', false, 'rpx'))
  })

  it('经典黑白不吃配色：切回黑白后不残留彩色强调', () => {
    expect(resolvePalette('threads', 'sakura')).toBe('honey')
    expect(skinTokens('threads', false, 'sakura')).toEqual({})
    expect(skinDeclarations('threads', false, 'rpx', 'tangerine')).toBe('')
    // 非默认皮肤才按用户选择生效
    expect(resolvePalette('sunny', 'sakura')).toBe('sakura')
    expect(resolvePalette('sunny', null)).toBe('honey')
  })

  it('配色只改强调色系，页底/卡片/中性文字仍由皮肤决定', () => {
    const untouched = ['bg', 'surface', 'surfaceMuted', 'text', 'textSecondary', 'textTertiary', 'border', 'cardBg']
    for (const palette of SKIN_PALETTES) {
      for (const key of [...Object.keys(palette.light), ...Object.keys(palette.dark)]) {
        expect(untouched, `${palette.id} 不应覆盖 ${key}`).not.toContain(key)
      }
      expect(Object.keys(palette.dark).sort()).toEqual(Object.keys(palette.light).sort())
    }
    const sunny = skinTokens('sunny', false, 'tangerine')
    expect(sunny.bg).toBe('#FFF7DE')
    expect(sunny.cta).toBe('#FFB878')
    expect(skinDeclarations('sunny', false, 'rpx', 'tangerine')).toContain('--feige-cta: #FFB878')
  })

  it.each(
    WITH_PALETTE.flatMap((skin) =>
      SKIN_PALETTES.filter((palette) => palette.id !== 'honey').flatMap((palette) =>
        (['light', 'dark'] as const).map((mode) => [skin.id, palette.id, mode] as const),
      ),
    ),
  )('%s + %s / %s 强调色对比度 ≥ 4.5:1', (id, paletteId, mode) => {
    const tokens = skinTokens(id, mode === 'dark', paletteId)
    const surface = tokens.surface ?? tokens.bg
    const pairs: Array<[string, string]> = [
      ['primary', 'bg'],
      ['primary', 'surface'],
      ['primary', 'primarySoft'],
      ['onCta', 'cta'],
      ['btnText', 'btnBg'],
      ['btnSoftText', 'btnSoftBg'],
    ]
    for (const [foreground, background] of pairs) {
      const value = contrast(tokens[foreground], tokens[background], surface)
      expect(value, `${id}+${paletteId}/${mode} ${foreground} on ${background}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('配色存储只接受已知值，未选择返回 null（回落到跟随主题）', () => {
    taro.getStorageSync.mockReturnValue('matcha')
    expect(readStoredSkinPalette()).toBe('matcha')
    taro.getStorageSync.mockReturnValue('neon')
    expect(readStoredSkinPalette()).toBeNull()
    expect(isSkinPaletteId('mist')).toBe(true)
    expect(isSkinPaletteId('honey')).toBe(true)
    expect(isSkinPaletteId('classic')).toBe(false)
    expect(SKIN_PALETTE_STORAGE_KEY).toBe('feige-ui-palette')
  })

  it('每套配色都带四语言可解析的标签键与画布可用的预览色', () => {
    for (const palette of SKIN_PALETTES) {
      expect(palette.labelKey.startsWith('mini.settings.palette')).toBe(true)
      if (palette.id === 'honey') expect(palette.preview).toBeNull()
      else {
        expect(palette.preview?.accent).toMatch(/^#[0-9A-F]{6}$/i)
        expect(palette.preview?.soft).toMatch(/^#[0-9A-F]{6}$/i)
      }
    }
  })
})
