/**
 * 界面皮肤（主题风格）注册表 —— 2026-11-30
 *
 * 页面只消费 design-tokens.scss 里的 --feige-* 变量，因此"再加一套 UI 语言"
 * 不需要改任何页面，只要在这里提供一组令牌覆盖：
 *  - 浅色 / 深色各一份（皮肤 × 深浅是两条正交轴，不是四种皮肤）；
 *  - 只覆盖颜色、圆角、阴影这类观感令牌，排版/间距/字号保持全站一致；
 *  - 值域与 page-skin 的令牌命名一致（camelCase → --feige-kebab-case）。
 *
 * 这里有且只有一份事实来源：H5 由 theme.ts 写 documentElement，weapp 无 DOM，
 * 由页面既有的 page-meta page-style 注入（所有页面都挂了这条通道）。
 * 新增皮肤 = 在 SKINS 里加一条定义 + 补 i18n 标签，无需动页面。
 *
 * 对比度约束见 ui-skins.spec.ts：非默认皮肤的关键文字/底色组合必须 ≥ 4.5:1。
 */

import Taro from '@tarojs/taro'
import { semanticTokensFor } from './skin-semantics'

export type SkinId = 'threads' | 'sunny' | 'mint' | 'ocean' | 'blossom' | 'sand'

/** 长度类令牌：值以 rpx 整数书写，weapp 直接下发 rpx，H5 折算成 px（1rpx = 0.5px）。 */
export const SKIN_LENGTH_TOKENS = new Set([
  'radiusXs', 'radiusSm', 'radiusMd', 'radiusLg', 'radiusXl',
  'btnRadius', 'cardRadius', 'cardPad', 'cardPadLg', 'inputRadius',
  'btnBorderWidth', 'cardBorderWidth', 'inputBorderWidth',
])

export interface SkinPreview {
  /** 页面底色 */
  bg: string
  /** 卡片面 */
  surface: string
  /** 强调色（按钮/标签） */
  accent: string
  /** 卡片上的文字色 */
  ink: string
}

export interface SkinDefinition {
  id: SkinId
  /** 设置页标签的 i18n key */
  labelKey: string
  /** 设置页预览缩略图用的三色（与 light 令牌同源，避免两处维护） */
  preview: SkinPreview
  light: Record<string, string>
  dark: Record<string, string>
}

/** 默认皮肤（Threads 黑白）不覆盖任何令牌：直接吃 design-tokens.scss 的基线。 */
const THREADS: SkinDefinition = {
  id: 'threads',
  labelKey: 'mini.settings.skinThreads',
  preview: { bg: '#ffffff', surface: '#efefef', accent: '#000000', ink: '#000000' },
  light: {},
  dark: {},
}

/**
 * 明亮黄（参考美团/生活服务类明亮黄系）：
 * 奶油黄页底 + 白卡 + 大圆角 + 黄色主行动键（深字），
 * 文字强调走深琥珀（primary），保证"黄色只做面、不做字"。
 */
const SUNNY: SkinDefinition = {
  id: 'sunny',
  labelKey: 'mini.settings.skinSunny',
  preview: { bg: '#FFF7DE', surface: '#FFFFFF', accent: '#FFD43B', ink: '#1A1A1A' },
  light: {
    bg: '#FFF7DE',
    surface: '#FFFFFF',
    surfaceMuted: '#FFF0C9',
    bgMuted: '#FFF0C9',
    text: '#1A1A1A',
    textSecondary: '#5C5C5C',
    textTertiary: '#6E6E6E',
    textPlaceholder: '#6B6355',
    border: '#F2E1A8',
    borderStrong: '#E6CF86',
    hairline: 'rgba(146, 103, 0, 0.12)',
    fieldBg: '#FFFCF2',
    fieldBorder: '#EFDEA4',

    primary: '#9A5B00',
    primaryStrong: '#7A4700',
    primaryLight: '#B06A00',
    primaryLighter: '#C98A2E',
    primarySoft: '#FFF1C7',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #C97A00 0%, #8A4E00 100%)',
    avatarGrad: 'linear-gradient(135deg, #FFE27A 0%, #FFC53D 100%)',

    accent: '#9A5B00',
    accentContrast: '#FFFFFF',
    accentSoft: '#FFF1C7',

    success: '#12B76A',
    successText: '#0B6B41',
    successBg: '#E8F7EE',
    warning: '#B45309',
    warningBg: '#FFF3DC',
    danger: '#E5484D',
    dangerText: '#C71F2D',
    dangerSolid: '#C71F2D',
    dangerBg: '#FFF0F0',
    info: '#2F80ED',
    infoText: '#0B5FBF',
    infoBg: '#EFF5FF',
    gold: '#92400E',
    unread: '#F97316',

    /* 主行动键：黄底 + 近黑字（12.2:1）。图片遮罩与危险实底各有独立令牌，不跟着翻。 */
    cta: '#FFD43B',
    ctaPress: '#F5C400',
    onCta: '#1A1A1A',
    onDanger: '#FFFFFF',
    onMedia: '#FFFFFF',
    /* 开关旋钮压黄轨：深色旋钮才看得见 */
    switchKnob: '#1A1A1A',

    btnBg: '#FFD43B',
    btnText: '#1A1A1A',
    btnSoftBg: '#FFF0C9',
    btnSoftText: '#7A4700',
    btnPlainBg: '#FFF0C9',
    btnPlainText: '#5C5C5C',
    ghostText: '#9A5B00',
    ghostBorderColor: '#C98A2E',
    cardBg: '#FFFFFF',
    cardBorderColor: '#F2E1A8',
    dividerColor: 'rgba(146, 103, 0, 0.12)',
    inputBg: '#FFFCF2',
    inputBorderColor: '#EFDEA4',
    shadowSoft: '0 6rpx 18rpx rgba(160, 110, 0, 0.10)',
    shadowHover: '0 10rpx 26rpx rgba(160, 110, 0, 0.16)',
    shadowPrimary: '0 8rpx 22rpx rgba(255, 186, 0, 0.30)',
    glass: 'rgba(255, 249, 224, 0.92)',

    glassNavBg: 'rgba(255, 248, 220, 0.34)',
    glassNavTint: 'rgba(255, 255, 255, 0.34)',
    glassNavBorder: 'rgba(255, 255, 255, 0.72)',
    glassNavHairline: 'rgba(146, 103, 0, 0.12)',
    glassNavSheen: 'rgba(255, 255, 255, 0.95)',
    glassNavActive: 'rgba(255, 212, 59, 0.30)',
    glassNavShadow: 'rgba(120, 80, 0, 0.22)',
    glassNavRim: 'rgba(255, 255, 255, 0.80)',
    glassNavInner: 'rgba(255, 255, 255, 0.30)',
    glassNavGlow: 'rgba(255, 200, 60, 0.20)',

    radiusSm: '16',
    radiusMd: '24',
    radiusLg: '32',
    radiusXl: '40',
    cardRadius: '32',
    cardPad: '28',
    cardPadLg: '32',
    inputRadius: '20',
    btnBorderWidth: '0',
    cardBorderWidth: '0',
    inputBorderWidth: '2',
  },
  dark: {
    bg: '#171207',
    surface: '#221B0C',
    surfaceMuted: '#2E2410',
    bgMuted: '#2E2410',
    text: '#FFF8E1',
    textSecondary: '#D6C9A6',
    textTertiary: '#A89A76',
    textPlaceholder: '#9C8F6E',
    border: '#3A2F13',
    borderStrong: '#4A3C1A',
    hairline: 'rgba(255, 226, 130, 0.16)',
    fieldBg: '#241D0D',
    fieldBorder: '#403414',

    primary: '#FFC53D',
    primaryStrong: '#FFB300',
    primaryLight: '#FFD166',
    primaryLighter: '#FFE08A',
    primarySoft: 'rgba(255, 197, 61, 0.16)',
    primaryContrast: '#1A1A1A',
    primaryGrad: 'linear-gradient(135deg, #FFD166 0%, #FFB300 100%)',
    avatarGrad: 'linear-gradient(135deg, #4A3C1A 0%, #2E2410 100%)',

    accent: '#FFC53D',
    accentContrast: '#1A1A1A',
    accentSoft: 'rgba(255, 197, 61, 0.16)',

    success: '#3DDC97',
    successText: '#3DDC97',
    successBg: 'rgba(18, 183, 106, 0.16)',
    warning: '#FFC53D',
    warningBg: 'rgba(255, 197, 61, 0.14)',
    danger: '#FF6B6B',
    dangerText: '#FF9C9C',
    dangerSolid: '#FF8A8A',
    dangerBg: 'rgba(255, 107, 107, 0.14)',
    info: '#69B1FF',
    infoText: '#69B1FF',
    infoBg: 'rgba(47, 128, 237, 0.16)',
    gold: '#FFC53D',
    unread: '#FF9F45',

    cta: '#FFD43B',
    ctaPress: '#FFC300',
    onCta: '#1A1A1A',
    onDanger: '#1A1A1A',
    onMedia: '#FFFFFF',
    switchKnob: '#1A1A1A',

    btnBg: '#FFD43B',
    btnText: '#1A1A1A',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#D6C9A6',
    btnPlainBg: 'rgba(255, 255, 255, 0.10)',
    btnPlainText: '#D6C9A6',
    ghostText: '#FFC53D',
    ghostBorderColor: '#FFC53D',
    cardBg: '#221B0C',
    cardBorderColor: '#3A2F13',
    dividerColor: 'rgba(255, 226, 130, 0.16)',
    inputBg: '#241D0D',
    inputBorderColor: '#403414',
    shadowSoft: '0 6rpx 18rpx rgba(0, 0, 0, 0.5)',
    shadowHover: '0 10rpx 26rpx rgba(0, 0, 0, 0.55)',
    shadowPrimary: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
    glass: 'rgba(30, 24, 10, 0.92)',

    glassNavBg: 'rgba(28, 22, 8, 0.30)',
    glassNavTint: 'rgba(255, 255, 255, 0.04)',
    glassNavBorder: 'rgba(255, 255, 255, 0.26)',
    glassNavHairline: 'rgba(255, 255, 255, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.55)',
    glassNavActive: 'rgba(255, 212, 59, 0.20)',
    glassNavShadow: 'rgba(0, 0, 0, 0.60)',
    glassNavRim: 'rgba(255, 255, 255, 0.34)',
    glassNavInner: 'rgba(255, 255, 255, 0.10)',
    glassNavGlow: 'rgba(255, 200, 60, 0.16)',

    radiusSm: '16',
    radiusMd: '24',
    radiusLg: '32',
    radiusXl: '40',
    cardRadius: '32',
    cardPad: '28',
    cardPadLg: '32',
    inputRadius: '20',
    btnBorderWidth: '0',
    cardBorderWidth: '0',
    inputBorderWidth: '2',
  },
}

/**
 * 薄荷绿（社区/工具类的清爽变体）：白底薄荷面 + 深绿主色，
 * 主行动键用深绿实底 + 白字，不依赖"浅底深字"的反色机制。
 */
const MINT: SkinDefinition = {
  id: 'mint',
  labelKey: 'mini.settings.skinMint',
  preview: { bg: '#F2FBF6', surface: '#FFFFFF', accent: '#067647', ink: '#10231A' },
  light: {
    bg: '#F2FBF6',
    surface: '#FFFFFF',
    surfaceMuted: '#E3F5EC',
    bgMuted: '#E3F5EC',
    text: '#10231A',
    textSecondary: '#4A5D53',
    textTertiary: '#5E7068',
    textPlaceholder: '#5E7068',
    border: '#DCEFE5',
    borderStrong: '#C7E4D7',
    hairline: 'rgba(6, 78, 59, 0.10)',
    fieldBg: '#F9FEFB',
    fieldBorder: '#D5EBE0',

    primary: '#0B6B4F',
    primaryStrong: '#07553E',
    primaryLight: '#12805F',
    primaryLighter: '#3B9C7C',
    primarySoft: '#DDF3E7',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #12805F 0%, #07553E 100%)',
    avatarGrad: 'linear-gradient(135deg, #9FE7C6 0%, #52C79B 100%)',

    accent: '#0B6B4F',
    accentContrast: '#FFFFFF',
    accentSoft: '#DDF3E7',

    success: '#12B76A',
    successText: '#067647',
    successBg: '#E7F8F0',
    warning: '#B45309',
    warningBg: '#FFF4E2',
    danger: '#E5484D',
    dangerText: '#C71F2D',
    dangerSolid: '#C71F2D',
    dangerBg: '#FFF1F1',
    info: '#2F80ED',
    infoText: '#0B5FBF',
    infoBg: '#EFF5FF',
    gold: '#92400E',
    unread: '#067647',

    cta: '#067647',
    ctaPress: '#05603A',
    onCta: '#FFFFFF',
    onDanger: '#FFFFFF',
    onMedia: '#FFFFFF',
    switchKnob: '#FFFFFF',

    btnBg: '#067647',
    btnText: '#FFFFFF',
    btnSoftBg: '#DDF3E7',
    btnSoftText: '#07553E',
    btnPlainBg: '#E3F5EC',
    btnPlainText: '#4A5D53',
    ghostText: '#0B6B4F',
    ghostBorderColor: '#12805F',
    cardBg: '#FFFFFF',
    cardBorderColor: '#DCEFE5',
    dividerColor: 'rgba(6, 78, 59, 0.10)',
    inputBg: '#F9FEFB',
    inputBorderColor: '#D5EBE0',
    shadowSoft: '0 4rpx 14rpx rgba(11, 107, 79, 0.08)',
    shadowHover: '0 8rpx 22rpx rgba(11, 107, 79, 0.12)',
    shadowPrimary: '0 6rpx 18rpx rgba(6, 118, 71, 0.20)',
    glass: 'rgba(242, 251, 246, 0.92)',

    glassNavBg: 'rgba(240, 253, 247, 0.32)',
    glassNavTint: 'rgba(255, 255, 255, 0.30)',
    glassNavBorder: 'rgba(255, 255, 255, 0.70)',
    glassNavHairline: 'rgba(6, 78, 59, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.92)',
    glassNavActive: 'rgba(18, 183, 106, 0.20)',
    glassNavShadow: 'rgba(6, 78, 59, 0.20)',
    glassNavRim: 'rgba(255, 255, 255, 0.78)',
    glassNavInner: 'rgba(255, 255, 255, 0.28)',
    glassNavGlow: 'rgba(18, 183, 106, 0.16)',

    radiusSm: '14',
    radiusMd: '20',
    radiusLg: '24',
    radiusXl: '28',
    cardRadius: '24',
    cardPad: '24',
    cardPadLg: '28',
    inputRadius: '18',
    btnBorderWidth: '0',
    cardBorderWidth: '0',
    inputBorderWidth: '2',
  },
  dark: {
    bg: '#07120D',
    surface: '#0F1E17',
    surfaceMuted: '#173026',
    bgMuted: '#173026',
    text: '#EAF7F0',
    textSecondary: '#A9C6B9',
    textTertiary: '#7E9A8C',
    textPlaceholder: '#8AA79A',
    border: '#1E3A2E',
    borderStrong: '#2A4C3C',
    hairline: 'rgba(160, 255, 220, 0.14)',
    fieldBg: '#0C1A14',
    fieldBorder: '#27473A',

    primary: '#4ADE9B',
    primaryStrong: '#34D399',
    primaryLight: '#6EE7B7',
    primaryLighter: '#A7F3D0',
    primarySoft: 'rgba(74, 222, 155, 0.16)',
    primaryContrast: '#04160F',
    primaryGrad: 'linear-gradient(135deg, #6EE7B7 0%, #34D399 100%)',
    avatarGrad: 'linear-gradient(135deg, #1E3A2E 0%, #0F1E17 100%)',

    accent: '#4ADE9B',
    accentContrast: '#04160F',
    accentSoft: 'rgba(74, 222, 155, 0.16)',

    success: '#3DDC97',
    successText: '#3DDC97',
    successBg: 'rgba(18, 183, 106, 0.16)',
    warning: '#FFC53D',
    warningBg: 'rgba(255, 197, 61, 0.14)',
    danger: '#FF6B6B',
    dangerText: '#FF9C9C',
    dangerSolid: '#FF8A8A',
    dangerBg: 'rgba(255, 107, 107, 0.14)',
    info: '#69B1FF',
    infoText: '#69B1FF',
    infoBg: 'rgba(47, 128, 237, 0.16)',
    gold: '#FFC53D',
    unread: '#34D399',

    cta: '#34D399',
    ctaPress: '#059669',
    onCta: '#04160F',
    onDanger: '#1A1A1A',
    onMedia: '#FFFFFF',
    switchKnob: '#04160F',

    btnBg: '#34D399',
    btnText: '#04160F',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#A9C6B9',
    btnPlainBg: 'rgba(255, 255, 255, 0.10)',
    btnPlainText: '#A9C6B9',
    ghostText: '#4ADE9B',
    ghostBorderColor: '#4ADE9B',
    cardBg: '#0F1E17',
    cardBorderColor: '#1E3A2E',
    dividerColor: 'rgba(160, 255, 220, 0.14)',
    inputBg: '#0C1A14',
    inputBorderColor: '#27473A',
    shadowSoft: '0 4rpx 14rpx rgba(0, 0, 0, 0.5)',
    shadowHover: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
    shadowPrimary: '0 6rpx 18rpx rgba(0, 0, 0, 0.55)',
    glass: 'rgba(7, 18, 13, 0.92)',

    glassNavBg: 'rgba(12, 26, 20, 0.30)',
    glassNavTint: 'rgba(255, 255, 255, 0.04)',
    glassNavBorder: 'rgba(255, 255, 255, 0.24)',
    glassNavHairline: 'rgba(255, 255, 255, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.5)',
    glassNavActive: 'rgba(52, 211, 153, 0.20)',
    glassNavShadow: 'rgba(0, 0, 0, 0.6)',
    glassNavRim: 'rgba(255, 255, 255, 0.32)',
    glassNavInner: 'rgba(255, 255, 255, 0.10)',
    glassNavGlow: 'rgba(52, 211, 153, 0.14)',

    radiusSm: '14',
    radiusMd: '20',
    radiusLg: '24',
    radiusXl: '28',
    cardRadius: '24',
    cardPad: '24',
    cardPadLg: '28',
    inputRadius: '18',
    btnBorderWidth: '0',
    cardBorderWidth: '0',
    inputBorderWidth: '2',
  },
}

/**
 * 海盐蓝（资讯/服务类的冷静变体）：浅蓝页底 + 白卡 + 中圆角，
 * 主行动键用深蓝实底 + 白字；文字强调走深蓝（primary），浅蓝只做面。
 */
const OCEAN: SkinDefinition = {
  id: 'ocean',
  labelKey: 'mini.settings.skinOcean',
  preview: { bg: '#F3F8FF', surface: '#FFFFFF', accent: '#1565C0', ink: '#0A1B2E' },
  light: {
    bg: '#F3F8FF',
    surface: '#FFFFFF',
    surfaceMuted: '#E4EFFC',
    bgMuted: '#E4EFFC',
    text: '#0A1B2E',
    textSecondary: '#44576B',
    textTertiary: '#566B80',
    textPlaceholder: '#647A90',
    border: '#D5E4F5',
    borderStrong: '#B9D3EE',
    hairline: 'rgba(13, 71, 161, 0.10)',
    fieldBg: '#FAFCFF',
    fieldBorder: '#CFE0F4',

    primary: '#0B4F9E',
    primaryStrong: '#083C78',
    primaryLight: '#1466B8',
    primaryLighter: '#4A8FD6',
    primarySoft: '#DCEBFF',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #1466B8 0%, #083C78 100%)',
    avatarGrad: 'linear-gradient(135deg, #A9CDFF 0%, #5A9BF0 100%)',

    accent: '#0B4F9E',
    accentContrast: '#FFFFFF',
    accentSoft: '#DCEBFF',

    success: '#12B76A',
    successText: '#067647',
    successBg: '#E8F7EE',
    warning: '#B45309',
    warningBg: '#FFF3DC',
    danger: '#E5484D',
    dangerText: '#C71F2D',
    dangerSolid: '#C71F2D',
    dangerBg: '#FFF0F0',
    info: '#2F80ED',
    infoText: '#0B5FBF',
    infoBg: '#EFF5FF',
    gold: '#92400E',
    unread: '#1565C0',

    cta: '#1565C0',
    ctaPress: '#0D4C96',
    onCta: '#FFFFFF',
    onDanger: '#FFFFFF',
    onMedia: '#FFFFFF',
    switchKnob: '#FFFFFF',

    btnBg: '#1565C0',
    btnText: '#FFFFFF',
    btnSoftBg: '#DCEBFF',
    btnSoftText: '#0B4F9E',
    btnPlainBg: '#E4EFFC',
    btnPlainText: '#44576B',
    ghostText: '#0B4F9E',
    ghostBorderColor: '#4A8FD6',
    cardBg: '#FFFFFF',
    cardBorderColor: '#D5E4F5',
    dividerColor: 'rgba(13, 71, 161, 0.10)',
    inputBg: '#FAFCFF',
    inputBorderColor: '#CFE0F4',
    shadowSoft: '0 4rpx 14rpx rgba(11, 79, 158, 0.08)',
    shadowHover: '0 8rpx 22rpx rgba(11, 79, 158, 0.12)',
    shadowPrimary: '0 6rpx 18rpx rgba(21, 101, 192, 0.22)',
    glass: 'rgba(243, 248, 255, 0.92)',

    glassNavBg: 'rgba(240, 247, 255, 0.32)',
    glassNavTint: 'rgba(255, 255, 255, 0.30)',
    glassNavBorder: 'rgba(255, 255, 255, 0.70)',
    glassNavHairline: 'rgba(13, 71, 161, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.92)',
    glassNavActive: 'rgba(21, 101, 192, 0.18)',
    glassNavShadow: 'rgba(13, 71, 161, 0.22)',
    glassNavRim: 'rgba(255, 255, 255, 0.78)',
    glassNavInner: 'rgba(255, 255, 255, 0.28)',
    glassNavGlow: 'rgba(74, 143, 214, 0.16)',

    radiusSm: '16',
    radiusMd: '22',
    radiusLg: '28',
    radiusXl: '32',
    cardRadius: '28',
    cardPad: '26',
    cardPadLg: '30',
    inputRadius: '18',
    btnBorderWidth: '0',
    cardBorderWidth: '0',
    inputBorderWidth: '2',
  },
  dark: {
    bg: '#06111E',
    surface: '#0C1B2C',
    surfaceMuted: '#13273C',
    bgMuted: '#13273C',
    text: '#E9F2FC',
    textSecondary: '#A9C1D8',
    textTertiary: '#7E97AF',
    textPlaceholder: '#8AA2B8',
    border: '#1B344B',
    borderStrong: '#274760',
    hairline: 'rgba(140, 200, 255, 0.14)',
    fieldBg: '#0A1726',
    fieldBorder: '#234059',

    primary: '#8FC7FF',
    primaryStrong: '#6FB4FF',
    primaryLight: '#A9D2FF',
    primaryLighter: '#CCE6FF',
    primarySoft: 'rgba(143, 199, 255, 0.12)',
    primaryContrast: '#06121F',
    primaryGrad: 'linear-gradient(135deg, #A9D2FF 0%, #6FB4FF 100%)',
    avatarGrad: 'linear-gradient(135deg, #1B344B 0%, #0C1B2C 100%)',

    accent: '#8FC7FF',
    accentContrast: '#06121F',
    accentSoft: 'rgba(143, 199, 255, 0.12)',

    success: '#3DDC97',
    successText: '#3DDC97',
    successBg: 'rgba(18, 183, 106, 0.16)',
    warning: '#FFC53D',
    warningBg: 'rgba(255, 197, 61, 0.14)',
    danger: '#FF6B6B',
    dangerText: '#FF9C9C',
    dangerSolid: '#FF8A8A',
    dangerBg: 'rgba(255, 107, 107, 0.14)',
    info: '#69B1FF',
    infoText: '#69B1FF',
    infoBg: 'rgba(47, 128, 237, 0.16)',
    gold: '#FFC53D',
    unread: '#6FB4FF',

    cta: '#6FB4FF',
    ctaPress: '#4A9BFF',
    onCta: '#06121F',
    onDanger: '#1A1A1A',
    onMedia: '#FFFFFF',
    switchKnob: '#06121F',

    btnBg: '#6FB4FF',
    btnText: '#06121F',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#A9C1D8',
    btnPlainBg: 'rgba(255, 255, 255, 0.10)',
    btnPlainText: '#A9C1D8',
    ghostText: '#8FC7FF',
    ghostBorderColor: '#6FB4FF',
    cardBg: '#0C1B2C',
    cardBorderColor: '#1B344B',
    dividerColor: 'rgba(140, 200, 255, 0.14)',
    inputBg: '#0A1726',
    inputBorderColor: '#234059',
    shadowSoft: '0 4rpx 14rpx rgba(0, 0, 0, 0.50)',
    shadowHover: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
    shadowPrimary: '0 6rpx 18rpx rgba(0, 0, 0, 0.55)',
    glass: 'rgba(6, 17, 30, 0.92)',

    glassNavBg: 'rgba(10, 23, 38, 0.30)',
    glassNavTint: 'rgba(255, 255, 255, 0.04)',
    glassNavBorder: 'rgba(255, 255, 255, 0.24)',
    glassNavHairline: 'rgba(255, 255, 255, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.50)',
    glassNavActive: 'rgba(74, 155, 255, 0.20)',
    glassNavShadow: 'rgba(0, 0, 0, 0.60)',
    glassNavRim: 'rgba(255, 255, 255, 0.32)',
    glassNavInner: 'rgba(255, 255, 255, 0.10)',
    glassNavGlow: 'rgba(74, 155, 255, 0.16)',

    radiusSm: '16',
    radiusMd: '22',
    radiusLg: '28',
    radiusXl: '32',
    cardRadius: '28',
    cardPad: '26',
    cardPadLg: '30',
    inputRadius: '18',
    btnBorderWidth: '0',
    cardBorderWidth: '0',
    inputBorderWidth: '2',
  },
}

/**
 * 樱花粉（blossom）：奶油粉页底 + 白卡 + 玫红行动键。
 * 复用 ocean 的语义色与圆角/间距，仅换品牌色与中性色；对比度由 spec 逐套校验。
 */
const BLOSSOM: SkinDefinition = {
  id: 'blossom',
  labelKey: 'mini.settings.skinBlossom',
  preview: { bg: '#FFF5F7', surface: '#FFFFFF', accent: '#B3155A', ink: '#2B1219' },
  light: {
    ...OCEAN.light,
    bg: '#FFF5F7',
    surface: '#FFFFFF',
    surfaceMuted: '#FFE7EE',
    bgMuted: '#FFE7EE',
    text: '#2B1219',
    textSecondary: '#5E4450',
    textTertiary: '#6D5560',
    textPlaceholder: '#7A6470',
    border: '#F2D5DF',
    borderStrong: '#E7BCCB',
    hairline: 'rgba(179, 21, 90, 0.10)',
    fieldBg: '#FFFBFC',
    fieldBorder: '#F0D2DD',
    primary: '#B3155A',
    primaryStrong: '#8E0F48',
    primaryLight: '#C93A78',
    primaryLighter: '#E07AA5',
    primarySoft: '#FCE4ED',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #C93A78 0%, #8E0F48 100%)',
    avatarGrad: 'linear-gradient(135deg, #F6BFD2 0%, #D9628F 100%)',
    accent: '#B3155A',
    accentContrast: '#FFFFFF',
    accentSoft: '#FCE4ED',
    unread: '#B3155A',
    cta: '#B3155A',
    ctaPress: '#8E0F48',
    onCta: '#FFFFFF',
    btnBg: '#B3155A',
    btnText: '#FFFFFF',
    btnSoftBg: '#FCE4ED',
    btnSoftText: '#8E0F48',
    btnPlainBg: '#FFE7EE',
    btnPlainText: '#5E4450',
    ghostText: '#B3155A',
    ghostBorderColor: '#E07AA5',
    cardBorderColor: '#F2D5DF',
    dividerColor: 'rgba(179, 21, 90, 0.10)',
    inputBg: '#FFFBFC',
    inputBorderColor: '#F0D2DD',
    shadowSoft: '0 4rpx 14rpx rgba(179, 21, 90, 0.08)',
    shadowHover: '0 8rpx 22rpx rgba(179, 21, 90, 0.12)',
    shadowPrimary: '0 6rpx 18rpx rgba(179, 21, 90, 0.22)',
    glass: 'rgba(255, 245, 247, 0.92)',
    glassNavBg: 'rgba(255, 243, 246, 0.32)',
    glassNavTint: 'rgba(255, 255, 255, 0.30)',
    glassNavBorder: 'rgba(255, 255, 255, 0.70)',
    glassNavHairline: 'rgba(179, 21, 90, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.92)',
    glassNavActive: 'rgba(179, 21, 90, 0.18)',
    glassNavShadow: 'rgba(142, 15, 72, 0.22)',
    glassNavRim: 'rgba(255, 255, 255, 0.78)',
    glassNavInner: 'rgba(255, 255, 255, 0.28)',
    glassNavGlow: 'rgba(224, 122, 165, 0.16)',
  },
  dark: {
    ...OCEAN.dark,
    bg: '#170A10',
    surface: '#241019',
    surfaceMuted: '#321725',
    bgMuted: '#321725',
    text: '#FBEAF0',
    textSecondary: '#D3B3C2',
    textTertiary: '#A98A9A',
    textPlaceholder: '#B99CAB',
    border: '#3A2030',
    borderStrong: '#4E2C40',
    hairline: 'rgba(255, 153, 187, 0.14)',
    fieldBg: '#1D0D15',
    fieldBorder: '#452538',
    primary: '#FF9EC0',
    primaryStrong: '#FF7DAE',
    primaryLight: '#FFB8D1',
    primaryLighter: '#FFD6E4',
    primarySoft: 'rgba(255, 158, 192, 0.12)',
    primaryContrast: '#1A0A10',
    primaryGrad: 'linear-gradient(135deg, #FFB8D1 0%, #FF7DAE 100%)',
    avatarGrad: 'linear-gradient(135deg, #4E2C40 0%, #241019 100%)',
    accent: '#FF9EC0',
    accentContrast: '#1A0A10',
    accentSoft: 'rgba(255, 158, 192, 0.12)',
    unread: '#FF9EC0',
    cta: '#FF7DAE',
    ctaPress: '#FF9EC0',
    onCta: '#1A0A10',
    btnBg: '#FF7DAE',
    btnText: '#1A0A10',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#D3B3C2',
    btnPlainBg: 'rgba(255, 255, 255, 0.10)',
    btnPlainText: '#D3B3C2',
    ghostText: '#FF9EC0',
    ghostBorderColor: '#FF7DAE',
    cardBorderColor: '#3A2030',
    dividerColor: 'rgba(255, 153, 187, 0.14)',
    inputBg: '#1D0D15',
    inputBorderColor: '#452538',
    shadowSoft: '0 4rpx 14rpx rgba(0, 0, 0, 0.50)',
    shadowHover: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
    shadowPrimary: '0 6rpx 18rpx rgba(0, 0, 0, 0.55)',
    glass: 'rgba(23, 10, 16, 0.92)',
    glassNavBg: 'rgba(36, 16, 25, 0.30)',
    glassNavTint: 'rgba(255, 255, 255, 0.04)',
    glassNavBorder: 'rgba(255, 255, 255, 0.24)',
    glassNavHairline: 'rgba(255, 255, 255, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.50)',
    glassNavActive: 'rgba(255, 125, 174, 0.20)',
    glassNavShadow: 'rgba(0, 0, 0, 0.60)',
    glassNavRim: 'rgba(255, 255, 255, 0.32)',
    glassNavInner: 'rgba(255, 255, 255, 0.10)',
    glassNavGlow: 'rgba(255, 125, 174, 0.16)',
  },
}

/**
 * 暖沙（sand）：燕麦色页底 + 白卡 + 焦糖棕行动键，偏校园纸张/手账气质。
 * 同样复用 ocean 的语义色与几何令牌，仅换品牌色与中性色。
 */
const SAND: SkinDefinition = {
  id: 'sand',
  labelKey: 'mini.settings.skinSand',
  preview: { bg: '#FAF4EA', surface: '#FFFFFF', accent: '#7A4A1E', ink: '#2A1D11' },
  light: {
    ...OCEAN.light,
    bg: '#FAF4EA',
    surface: '#FFFFFF',
    surfaceMuted: '#F0E4D2',
    bgMuted: '#F0E4D2',
    text: '#2A1D11',
    textSecondary: '#5D4A37',
    textTertiary: '#6E5A45',
    textPlaceholder: '#7C684F',
    border: '#E7D6BF',
    borderStrong: '#D8C0A0',
    hairline: 'rgba(122, 74, 30, 0.10)',
    fieldBg: '#FFFCF6',
    fieldBorder: '#E4D0B6',
    primary: '#7A4A1E',
    primaryStrong: '#5E3714',
    primaryLight: '#96602E',
    primaryLighter: '#B98A5E',
    primarySoft: '#F5E7D6',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #96602E 0%, #5E3714 100%)',
    avatarGrad: 'linear-gradient(135deg, #E8CFAC 0%, #B98A5E 100%)',
    accent: '#7A4A1E',
    accentContrast: '#FFFFFF',
    accentSoft: '#F5E7D6',
    unread: '#7A4A1E',
    cta: '#7A4A1E',
    ctaPress: '#5E3714',
    onCta: '#FFFFFF',
    btnBg: '#7A4A1E',
    btnText: '#FFFFFF',
    btnSoftBg: '#F5E7D6',
    btnSoftText: '#5E3714',
    btnPlainBg: '#F0E4D2',
    btnPlainText: '#5D4A37',
    ghostText: '#7A4A1E',
    ghostBorderColor: '#B98A5E',
    cardBorderColor: '#E7D6BF',
    dividerColor: 'rgba(122, 74, 30, 0.10)',
    inputBg: '#FFFCF6',
    inputBorderColor: '#E4D0B6',
    shadowSoft: '0 4rpx 14rpx rgba(122, 74, 30, 0.08)',
    shadowHover: '0 8rpx 22rpx rgba(122, 74, 30, 0.12)',
    shadowPrimary: '0 6rpx 18rpx rgba(122, 74, 30, 0.22)',
    glass: 'rgba(250, 244, 234, 0.92)',
    glassNavBg: 'rgba(250, 244, 234, 0.32)',
    glassNavTint: 'rgba(255, 255, 255, 0.30)',
    glassNavBorder: 'rgba(255, 255, 255, 0.70)',
    glassNavHairline: 'rgba(122, 74, 30, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.92)',
    glassNavActive: 'rgba(122, 74, 30, 0.18)',
    glassNavShadow: 'rgba(94, 55, 20, 0.22)',
    glassNavRim: 'rgba(255, 255, 255, 0.78)',
    glassNavInner: 'rgba(255, 255, 255, 0.28)',
    glassNavGlow: 'rgba(185, 138, 94, 0.16)',
  },
  dark: {
    ...OCEAN.dark,
    bg: '#140F09',
    surface: '#22190F',
    surfaceMuted: '#302416',
    bgMuted: '#302416',
    text: '#F7EDDD',
    textSecondary: '#D8C3A5',
    textTertiary: '#B49C7D',
    textPlaceholder: '#C2AA8B',
    border: '#3A2C1D',
    borderStrong: '#4F3B27',
    hairline: 'rgba(217, 164, 106, 0.14)',
    fieldBg: '#1A1309',
    fieldBorder: '#453423',
    primary: '#D9A46A',
    primaryStrong: '#C98F50',
    primaryLight: '#E5B985',
    primaryLighter: '#F0D3B2',
    primarySoft: 'rgba(217, 164, 106, 0.12)',
    primaryContrast: '#1A1208',
    primaryGrad: 'linear-gradient(135deg, #E5B985 0%, #C98F50 100%)',
    avatarGrad: 'linear-gradient(135deg, #4F3B27 0%, #22190F 100%)',
    accent: '#D9A46A',
    accentContrast: '#1A1208',
    accentSoft: 'rgba(217, 164, 106, 0.12)',
    unread: '#D9A46A',
    cta: '#D9A46A',
    ctaPress: '#C98F50',
    onCta: '#1A1208',
    btnBg: '#D9A46A',
    btnText: '#1A1208',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#D8C3A5',
    btnPlainBg: 'rgba(255, 255, 255, 0.10)',
    btnPlainText: '#D8C3A5',
    ghostText: '#D9A46A',
    ghostBorderColor: '#C98F50',
    cardBorderColor: '#3A2C1D',
    dividerColor: 'rgba(217, 164, 106, 0.14)',
    inputBg: '#1A1309',
    inputBorderColor: '#453423',
    shadowSoft: '0 4rpx 14rpx rgba(0, 0, 0, 0.50)',
    shadowHover: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
    shadowPrimary: '0 6rpx 18rpx rgba(0, 0, 0, 0.55)',
    glass: 'rgba(20, 15, 9, 0.92)',
    glassNavBg: 'rgba(34, 25, 15, 0.30)',
    glassNavTint: 'rgba(255, 255, 255, 0.04)',
    glassNavBorder: 'rgba(255, 255, 255, 0.24)',
    glassNavHairline: 'rgba(255, 255, 255, 0.10)',
    glassNavSheen: 'rgba(255, 255, 255, 0.50)',
    glassNavActive: 'rgba(217, 164, 106, 0.20)',
    glassNavShadow: 'rgba(0, 0, 0, 0.60)',
    glassNavRim: 'rgba(255, 255, 255, 0.32)',
    glassNavInner: 'rgba(255, 255, 255, 0.10)',
    glassNavGlow: 'rgba(201, 143, 80, 0.16)',
  },
}

const SKIN_DEFINITIONS: ReadonlyArray<SkinDefinition> = [THREADS, SUNNY, MINT, OCEAN, BLOSSOM, SAND]

/**
 * 状态色随皮肤走（2026-12-01）：皮肤只声明色相意图（自家 success/warning/danger/info），
 * 软底与文字色按该皮肤自己的页底/卡面重新推导，保证提示块与页面同调、并且仍然 4.5:1。
 *
 * 经典黑白不参与：它的状态色就是 design-tokens 基线，本来就是为白底/黑底调过的，
 * 给它再算一遍只会让"纯黑白"多出一层不属于它的颜色。
 */
function withSemanticTokens(skin: SkinDefinition): SkinDefinition {
  if (skin.id === 'threads') return skin
  return {
    ...skin,
    light: { ...skin.light, ...semanticTokensFor(skin.light, skin.light, false) },
    dark: { ...skin.dark, ...semanticTokensFor(skin.dark, skin.dark, true) },
  }
}

export const SKINS: ReadonlyArray<SkinDefinition> = SKIN_DEFINITIONS.map(withSemanticTokens)

/* ─── 配色（调色板）────────────────────────────────────────────────────────
   皮肤（界面风格）决定"页底色 / 卡片 / 圆角 / 中性色"，配色是叠在皮肤之上的第三条轴：
   只覆盖强调色系（primary / accent / cta / 按钮 / 彩色投影），页底与文字梯度仍归皮肤。
   `honey` = 跟随主题（不覆盖任何令牌），所以任何皮肤默认行为与加配色前一致。
   经典黑白（threads）不提供配色：切回黑白就是要纯黑白，配色不得残留。 */

export type SkinPaletteId = 'honey' | 'tangerine' | 'matcha' | 'mist' | 'sakura'

export interface SkinPaletteDefinition {
  id: SkinPaletteId
  /** 设置页标签的 i18n key */
  labelKey: string
  /** 色板预览：跟随主题时为 null，由设置页用当前皮肤主色兜底 */
  preview: { accent: string; soft: string } | null
  light: Record<string, string>
  dark: Record<string, string>
}

const HONEY: SkinPaletteDefinition = {
  id: 'honey',
  labelKey: 'mini.settings.paletteHoney',
  preview: null,
  light: {},
  dark: {},
}

/** 蜜橘：黄系皮肤的暖调亲兄弟，行动键浅橘 + 深棕字。 */
const TANGERINE: SkinPaletteDefinition = {
  id: 'tangerine',
  labelKey: 'mini.settings.paletteTangerine',
  preview: { accent: '#FFB878', soft: '#FFEBD6' },
  light: {
    primary: '#8A4400',
    primaryStrong: '#6E3600',
    primaryLight: '#A05200',
    primaryLighter: '#B9793A',
    primarySoft: '#FFEBD6',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #B25E0A 0%, #8A4400 100%)',
    avatarGrad: 'linear-gradient(135deg, #FFD3A6 0%, #FFA95C 100%)',
    accent: '#8A4400',
    accentContrast: '#FFFFFF',
    accentSoft: '#FFEBD6',
    cta: '#FFB878',
    ctaPress: '#FFA85C',
    onCta: '#3A1D00',
    switchKnob: '#3A1D00',
    btnBg: '#FFB878',
    btnText: '#3A1D00',
    btnSoftBg: '#FFEBD6',
    btnSoftText: '#7A3B00',
    ghostText: '#8A4400',
    ghostBorderColor: '#C98B4E',
    shadowPrimary: '0 8rpx 22rpx rgba(255, 138, 30, 0.28)',
  },
  dark: {
    primary: '#FFB067',
    primaryStrong: '#FFC48C',
    primaryLight: '#FF9C4A',
    primaryLighter: '#FFD6AE',
    primarySoft: '#3A2410',
    primaryContrast: '#2A1300',
    primaryGrad: 'linear-gradient(135deg, #FFC48C 0%, #FF9C4A 100%)',
    avatarGrad: 'linear-gradient(135deg, #4A2A10 0%, #2A1808 100%)',
    accent: '#FFB067',
    accentContrast: '#2A1300',
    accentSoft: '#3A2410',
    cta: '#FFAE63',
    ctaPress: '#FF9F4A',
    onCta: '#2A1300',
    switchKnob: '#2A1300',
    btnBg: '#FFAE63',
    btnText: '#2A1300',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#F2E1D0',
    ghostText: '#FFB067',
    ghostBorderColor: '#FFB067',
    shadowPrimary: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
  },
}

/** 抹茶：低饱和绿，避让 success 语义绿（只用作品牌强调，不用作状态色）。 */
const MATCHA: SkinPaletteDefinition = {
  id: 'matcha',
  labelKey: 'mini.settings.paletteMatcha',
  preview: { accent: '#CBE7A2', soft: '#EAF6D9' },
  light: {
    primary: '#3F6317',
    primaryStrong: '#2F4C10',
    primaryLight: '#4E771C',
    primaryLighter: '#7A9E45',
    primarySoft: '#EAF6D9',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #4F7A1C 0%, #3F6317 100%)',
    avatarGrad: 'linear-gradient(135deg, #DFF3C2 0%, #A9D36B 100%)',
    accent: '#3F6317',
    accentContrast: '#FFFFFF',
    accentSoft: '#EAF6D9',
    cta: '#CBE7A2',
    ctaPress: '#BCD98F',
    onCta: '#23330B',
    switchKnob: '#23330B',
    btnBg: '#CBE7A2',
    btnText: '#23330B',
    btnSoftBg: '#EAF6D9',
    btnSoftText: '#35530F',
    ghostText: '#3F6317',
    ghostBorderColor: '#9DBE72',
    shadowPrimary: '0 8rpx 22rpx rgba(120, 180, 60, 0.28)',
  },
  dark: {
    primary: '#B7D98B',
    primaryStrong: '#CBE6A8',
    primaryLight: '#A3CC74',
    primaryLighter: '#DDF0C4',
    primarySoft: '#26331A',
    primaryContrast: '#1C2A0B',
    primaryGrad: 'linear-gradient(135deg, #CBE6A8 0%, #A3CC74 100%)',
    avatarGrad: 'linear-gradient(135deg, #26331A 0%, #16200D 100%)',
    accent: '#B7D98B',
    accentContrast: '#1C2A0B',
    accentSoft: '#26331A',
    cta: '#C4E29C',
    ctaPress: '#B4D48A',
    onCta: '#23330B',
    switchKnob: '#23330B',
    btnBg: '#C4E29C',
    btnText: '#23330B',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#DCE9CC',
    ghostText: '#B7D98B',
    ghostBorderColor: '#B7D98B',
    shadowPrimary: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
  },
}

/** 雾蓝：冷静灰蓝，适合资讯/工具型页面。 */
const MIST: SkinPaletteDefinition = {
  id: 'mist',
  labelKey: 'mini.settings.paletteMist',
  preview: { accent: '#A8D3F0', soft: '#DFEEFB' },
  light: {
    primary: '#14517D',
    primaryStrong: '#0F3D5F',
    primaryLight: '#1A6699',
    primaryLighter: '#5D93B8',
    primarySoft: '#DFEEFB',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #1A6699 0%, #14517D 100%)',
    avatarGrad: 'linear-gradient(135deg, #BFDFF7 0%, #6FA9D2 100%)',
    accent: '#14517D',
    accentContrast: '#FFFFFF',
    accentSoft: '#DFEEFB',
    cta: '#A8D3F0',
    ctaPress: '#93C4E6',
    onCta: '#0B2B44',
    switchKnob: '#0B2B44',
    btnBg: '#A8D3F0',
    btnText: '#0B2B44',
    btnSoftBg: '#DFEEFB',
    btnSoftText: '#14517D',
    ghostText: '#14517D',
    ghostBorderColor: '#7FB0D3',
    shadowPrimary: '0 8rpx 22rpx rgba(60, 140, 210, 0.26)',
  },
  dark: {
    primary: '#9AC8EC',
    primaryStrong: '#B8DBF5',
    primaryLight: '#7FB4DE',
    primaryLighter: '#D3EAFB',
    primarySoft: '#1B2C3A',
    primaryContrast: '#08202F',
    primaryGrad: 'linear-gradient(135deg, #B8DBF5 0%, #7FB4DE 100%)',
    avatarGrad: 'linear-gradient(135deg, #1B2C3A 0%, #0E1B26 100%)',
    accent: '#9AC8EC',
    accentContrast: '#08202F',
    accentSoft: '#1B2C3A',
    cta: '#A8D3F0',
    ctaPress: '#93C4E6',
    onCta: '#0B2B44',
    switchKnob: '#0B2B44',
    btnBg: '#A8D3F0',
    btnText: '#0B2B44',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#CFE3F2',
    ghostText: '#9AC8EC',
    ghostBorderColor: '#9AC8EC',
    shadowPrimary: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
  },
}

/** 樱粉：偏生活/礼物的柔和粉，行动键浅粉 + 深玫瑰字。 */
const SAKURA: SkinPaletteDefinition = {
  id: 'sakura',
  labelKey: 'mini.settings.paletteSakura',
  preview: { accent: '#FFC2D2', soft: '#FCE3EB' },
  light: {
    primary: '#9B2450',
    primaryStrong: '#7C1B3F',
    primaryLight: '#B53462',
    primaryLighter: '#CE7E9C',
    primarySoft: '#FCE3EB',
    primaryContrast: '#FFFFFF',
    primaryGrad: 'linear-gradient(135deg, #B53462 0%, #9B2450 100%)',
    avatarGrad: 'linear-gradient(135deg, #FFD3DF 0%, #F08AA9 100%)',
    accent: '#9B2450',
    accentContrast: '#FFFFFF',
    accentSoft: '#FCE3EB',
    cta: '#FFC2D2',
    ctaPress: '#FBAFC3',
    onCta: '#461324',
    switchKnob: '#461324',
    btnBg: '#FFC2D2',
    btnText: '#461324',
    btnSoftBg: '#FCE3EB',
    btnSoftText: '#9B2450',
    ghostText: '#9B2450',
    ghostBorderColor: '#DB9DB2',
    shadowPrimary: '0 8rpx 22rpx rgba(230, 120, 160, 0.26)',
  },
  dark: {
    primary: '#F3A7BE',
    primaryStrong: '#FFC2D4',
    primaryLight: '#EC90AC',
    primaryLighter: '#FFD6E2',
    primarySoft: '#3A1F29',
    primaryContrast: '#2A0C14',
    primaryGrad: 'linear-gradient(135deg, #FFC2D4 0%, #EC90AC 100%)',
    avatarGrad: 'linear-gradient(135deg, #3A1F29 0%, #24121A 100%)',
    accent: '#F3A7BE',
    accentContrast: '#2A0C14',
    accentSoft: '#3A1F29',
    cta: '#FFC2D2',
    ctaPress: '#FBAFC3',
    onCta: '#461324',
    switchKnob: '#461324',
    btnBg: '#FFC2D2',
    btnText: '#461324',
    btnSoftBg: 'rgba(255, 255, 255, 0.10)',
    btnSoftText: '#F0D3DC',
    ghostText: '#F3A7BE',
    ghostBorderColor: '#F3A7BE',
    shadowPrimary: '0 8rpx 22rpx rgba(0, 0, 0, 0.55)',
  },
}

export const SKIN_PALETTES: ReadonlyArray<SkinPaletteDefinition> = [HONEY, TANGERINE, MATCHA, MIST, SAKURA]

export const SKIN_STORAGE_KEY = 'feige-ui-skin'
export const SKIN_PALETTE_STORAGE_KEY = 'feige-ui-palette'
/** 生效配色（皮肤已把经典黑白折算成 honey 之后的实际值），预留给原生组件/外部读取。 */
export const ACTIVE_PALETTE_STORAGE_KEY = 'feige-ui-palette-active'

export function isSkinId(value: unknown): value is SkinId {
  return typeof value === 'string' && SKINS.some((skin) => skin.id === value)
}

export function isSkinPaletteId(value: unknown): value is SkinPaletteId {
  return typeof value === 'string' && SKIN_PALETTES.some((palette) => palette.id === value)
}

/** 用户选过的配色；没选过返回 null（= 跟随主题，不覆盖任何令牌）。 */
export function readStoredSkinPalette(): SkinPaletteId | null {
  try {
    const stored = Taro.getStorageSync(SKIN_PALETTE_STORAGE_KEY)
    return isSkinPaletteId(stored) ? stored : null
  } catch {
    return null
  }
}

export function paletteById(id: SkinPaletteId): SkinPaletteDefinition {
  return SKIN_PALETTES.find((palette) => palette.id === id) ?? HONEY
}

/** 经典黑白不参与配色：始终回落"跟随主题"，避免纯黑白里残留彩色强调。 */
export function resolvePalette(skin: SkinId, palette: SkinPaletteId | null): SkinPaletteId {
  if (skin === 'threads') return 'honey'
  return palette && isSkinPaletteId(palette) ? palette : 'honey'
}

/** 用户是否显式选过皮肤；没选过返回 null，交给后台默认皮肤兜底（不能把"未选择"当成选了经典黑白）。 */
export function readStoredSkinPreference(): SkinId | null {
  try {
    const stored = Taro.getStorageSync(SKIN_STORAGE_KEY)
    return isSkinId(stored) ? stored : null
  } catch {
    return null
  }
}

export function readStoredSkin(): SkinId {
  return readStoredSkinPreference() ?? 'threads'
}

export function skinById(id: SkinId): SkinDefinition {
  return SKINS.find((skin) => skin.id === id) ?? THREADS
}

/**
 * 当前皮肤 + 配色在当前模式下的令牌表。
 * 默认皮肤返回空表（全部走基线）；配色 `honey`/空值不追加任何覆盖。
 */
export function skinTokens(
  id: SkinId,
  dark: boolean,
  palette: SkinPaletteId | null = null,
): Record<string, string> {
  const base = dark ? skinById(id).dark : skinById(id).light
  const overlay = dark ? paletteById(resolvePalette(id, palette)).dark : paletteById(resolvePalette(id, palette)).light
  return Object.keys(overlay).length ? { ...base, ...overlay } : base
}

/**
 * 单个令牌的最终 CSS 值：
 * - 长度令牌：weapp 下发 rpx，H5 折算 px；
 * - 复合值（阴影里带 6rpx 18rpx 这类单位）：H5 需要把内嵌 rpx 一并折算，
 *   否则整条 box-shadow 在浏览器里非法、阴影直接消失。
 */
export function skinRenderValue(token: string, raw: string, unit: 'rpx' | 'px'): string {
  if (SKIN_LENGTH_TOKENS.has(token)) {
    return `${unit === 'px' ? Number(raw) / 2 : Number(raw)}${unit}`
  }
  if (unit === 'px') return raw.replace(/(-?\d+(?:\.\d+)?)rpx/g, (_, n: string) => `${Number(n) / 2}px`)
  return raw
}

/**
 * 渲染成 CSS 变量声明串。
 * @param unit weapp = rpx（page-meta page-style 直接用）；H5 = px（1rpx 折算 0.5px）
 */
export function skinDeclarations(
  id: SkinId,
  dark: boolean,
  unit: 'rpx' | 'px',
  palette: SkinPaletteId | null = null,
): string {
  const tokens = skinTokens(id, dark, palette)
  const parts: string[] = []
  for (const [token, raw] of Object.entries(tokens)) {
    parts.push(`${skinCssVar(token)}: ${skinRenderValue(token, raw, unit)}`)
  }
  return parts.join('; ')
}

/**
 * 令牌 → CSS 变量名（camelCase → kebab-case，统一 `--feige-` 前缀）。
 * 与 page-skin.ts 的 skinCssVar 同一条规则：设置页的页面级覆盖与全站皮肤
 * 必须落在同一批变量上，否则两套覆盖会各写各的。
 */
export function skinCssVar(token: string): string {
  return `--feige-${token.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}`
}

/* ─── 底栏跟随皮肤（2026-11-30） ────────────────────────────────────────────
   weapp 自定义 tabBar 是原生组件，读不到页面级 CSS 变量，也 import 不了 TS。
   因此由端上把"当前生效皮肤"折算成一组极小的底栏色板写进 storage，原生组件只读不推导；
   H5 外壳直接用同一函数计算，保证两端同色。 */

/** 生效皮肤（用户选择与后台强制合成后的结果）；设置页据此高亮，原生底栏据此取色板。 */
export const ACTIVE_SKIN_STORAGE_KEY = 'feige-ui-skin-active'
/** 底栏色板 storage：{ skin, light: SkinChrome, dark: SkinChrome }。 */
export const SKIN_CHROME_STORAGE_KEY = 'feige-ui-skin-chrome'

export interface SkinChrome {
  /** 底栏底色 */
  bg: string
  /** 选中态图标/文字色 */
  fg: string
  /** 未选中态色 */
  muted: string
  /** 皮肤主色（选中态强调） */
  primary: string
  /** 分隔线色 */
  border: string
}

/** 经典黑白的基线色板：与 design-tokens 的 --feige-bg/text/text-tertiary 对齐。 */
const BASE_CHROME: { light: SkinChrome; dark: SkinChrome } = {
  light: { bg: '#ffffff', fg: '#101010', muted: '#767676', primary: '#101010', border: 'rgba(0, 0, 0, 0.08)' },
  dark: { bg: '#101010', fg: '#f5f5f7', muted: '#878787', primary: '#f5f5f7', border: 'rgba(255, 255, 255, 0.08)' },
}

/** 某套皮肤在某模式下应下发给原生底栏的色板（默认皮肤回落基线；配色只改主色）。 */
export function skinChrome(id: SkinId, dark: boolean, palette: SkinPaletteId | null = null): SkinChrome {
  const base = dark ? BASE_CHROME.dark : BASE_CHROME.light
  const tokens = skinTokens(id, dark, palette)
  return {
    bg: tokens.bg ?? base.bg,
    fg: tokens.text ?? base.fg,
    muted: tokens.textTertiary ?? base.muted,
    primary: tokens.primary ?? base.primary,
    border: tokens.border ?? base.border,
  }
}
