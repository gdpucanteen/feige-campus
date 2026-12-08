<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <!-- 整页低代码宿主：settings-lowcode 已发布 → 渲染低代码整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="settings-lowcode">
  <view class="v2-settings">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <feige-loading v-if="state === 'loading'" :text="t('mini.tpl.loading-2')" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-settings__body">
      <!-- 通知设置入口：跳转独立通知设置页（5 个总开关 + 免打扰时段） -->
      <view class="v2-settings__card">
        <view class="v2-settings__option feige-press" @tap="goNotificationSettings">
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ t('mini.notif.entryTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.notif.entryHint') }}</text>
          </view>
          <view class="feige-i feige-i-right v2-settings__chevron" />
        </view>
      </view>

      <view class="v2-settings__card">
        <view class="v2-settings__option feige-press" data-test="school-sanctions-entry" @tap="goSchoolSanctions">
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ t('mini.sanctions.title') }}</text>
          </view>
          <view class="feige-i feige-i-right v2-settings__chevron" />
        </view>
      </view>

      <!-- 私信策略：四档单选；拒绝统一 ACCESS_DENIED，不回带策略名，页面也不承诺"对方能探测到你的设置" -->
      <view class="v2-settings__card">
        <text class="v2-settings__card-title">{{ t('mini.settings.dmPermissionTitle') }}</text>
        <view
          v-for="option in DM_OPTIONS"
          :key="option.value"
          class="v2-settings__option feige-press"
          :class="{ 'v2-settings__option--active': form.directMessagePolicy === option.value }"
          @tap="() => (form.directMessagePolicy = option.value)"
        >
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ option.label }}</text>
            <text class="v2-settings__option-hint">{{ option.hint }}</text>
          </view>
          <view v-if="form.directMessagePolicy === option.value" class="feige-i feige-i-check-indigo v2-settings__check" />
        </view>
      </view>

      <!-- 语言（R-12 第三批）：四语言即时切换并持久化（setLocale 写 storage，重进后保持） -->
      <view class="v2-settings__card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.languageTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.languageHint') }}</text>
          </view>
        </view>
        <view
          v-for="option in LOCALE_OPTIONS"
          :key="option.value"
          class="v2-settings__option feige-press"
          :class="{ 'v2-settings__option--active': activeLocale === option.value }"
          @tap="localeStore.setLocale(option.value)"
        >
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ option.label }}</text>
          </view>
          <view v-if="activeLocale === option.value" class="feige-i feige-i-check-indigo v2-settings__check" />
        </view>
      </view>

      <view class="v2-settings__card v2-settings__theme-card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.themeTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.themeHint') }}</text>
          </view>
          <text class="v2-settings__theme-state">{{ activeThemeLabel }}</text>
        </view>
        <view class="v2-settings__theme-options">
          <view
            v-for="option in THEME_OPTIONS"
            :key="option.value"
            class="v2-settings__theme-option feige-press"
            :class="{ 'v2-settings__theme-option--active': mode === option.value }"
            @tap="chooseTheme(option.value)"
          >
            <view class="v2-settings__theme-preview" :class="`v2-settings__theme-preview--${option.value}`">
              <view class="v2-settings__preview-bar"></view>
              <view class="v2-settings__preview-line v2-settings__preview-line--long"></view>
              <view class="v2-settings__preview-line"></view>
            </view>
            <view class="v2-settings__theme-label-row">
              <text class="v2-settings__theme-label">{{ option.label }}</text>
              <view v-if="mode === option.value" class="feige-i feige-i-check-indigo v2-settings__check" />
            </view>
          </view>
        </view>
      </view>

      <!--
        界面风格：与深浅模式正交的第二条轴（皮肤 × 深浅）。
        后台强制统一（FORCED）时整块隐藏——用户没有可选项，就不该看到一个点不动的设置；
        解除强制后这块连同用户原有选择一起回来（偏好一直存在本地，没被覆盖过）。
      -->
      <view v-if="!skinLocked" class="v2-settings__card v2-settings__theme-card" data-test="settings-skin-card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.skinTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.skinHint') }}</text>
          </view>
          <text class="v2-settings__theme-state">{{ activeSkinLabel }}</text>
        </view>
        <view class="v2-settings__skin-options">
          <view
            v-for="skin in SKINS"
            :key="skin.id"
            class="v2-settings__skin-option feige-press"
            :class="{ 'v2-settings__skin-option--active': skinId === skin.id }"
            @tap="chooseSkin(skin.id)"
          >
            <view class="v2-settings__skin-preview" :style="{ background: skin.preview.bg }">
              <view class="v2-settings__skin-card" :style="{ background: skin.preview.surface }">
                <view class="v2-settings__skin-dot" :style="{ background: skin.preview.ink }"></view>
                <view class="v2-settings__skin-line" :style="{ background: skin.preview.ink }"></view>
                <view class="v2-settings__skin-pill" :style="{ background: skin.preview.accent }"></view>
              </view>
            </view>
            <view class="v2-settings__theme-label-row">
              <text class="v2-settings__theme-label">{{ t(skin.labelKey) }}</text>
              <view v-if="skinId === skin.id" class="feige-i feige-i-check-indigo v2-settings__check" />
            </view>
          </view>
        </view>

        <!-- 配色：叠在所选主题之上的强调色，页底/卡片/圆角仍归主题；经典黑白不提供配色 -->
        <view v-if="skinId !== 'threads'" class="v2-settings__palette">
          <view class="v2-settings__palette-head">
            <text class="v2-settings__option-hint">{{ t('mini.settings.paletteHint') }}</text>
            <text class="v2-settings__theme-state">{{ currentPaletteLabel }}</text>
          </view>
          <view class="v2-settings__palette-options">
            <view
              v-for="palette in PALETTES"
              :key="palette.id"
              class="v2-settings__palette-option feige-press"
              :class="{ 'v2-settings__palette-option--active': paletteId === palette.id }"
              @tap="choosePalette(palette.id)"
            >
              <view class="v2-settings__palette-swatch" :style="{ background: paletteSwatch(palette).soft }">
                <view class="v2-settings__palette-dot" :style="{ background: paletteSwatch(palette).accent }"></view>
              </view>
              <text class="v2-settings__palette-label">{{ t(palette.labelKey) }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- 字号五档：展示偏好，与主题一样本地即时生效，不进服务端隐私表单 -->
      <view class="v2-settings__card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.fontTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.fontHint') }}</text>
          </view>
          <text class="v2-settings__theme-state">{{ activeFontLabel }}</text>
        </view>
        <view class="v2-settings__font-options">
          <view
            v-for="option in FONT_OPTIONS"
            :key="option.value"
            class="v2-settings__font-option feige-press"
            :class="{ 'v2-settings__font-option--active': fontScale === option.value }"
            @tap="chooseFont(option.value)"
          >
            <text class="v2-settings__font-sample" :style="{ fontSize: option.samplePx + 'px' }"> {{ t('mini.settings.fontSample') }}</text>
            <text class="v2-settings__theme-label">{{ option.label }}</text>
          </view>
        </view>
      </view>

      <!-- 展示类开关：每项一个事实一行；全量 upsert 由服务端读-合并-写保证 -->
      <view class="v2-settings__card">
        <view
          v-for="toggle in TOGGLES"
          :key="toggle.key"
          class="v2-settings__switch-row feige-press"
          @tap="() => (form[toggle.key] = !form[toggle.key])"
        >
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ toggle.label }}</text>
          </view>
          <view class="v2-settings__switch" :class="{ 'v2-settings__switch--on': form[toggle.key] }">
            <view class="v2-settings__switch-knob" />
          </view>
        </view>
      </view>

      <!-- 通知退订：服务端即时保存，独立于隐私表单的「保存设置」按钮 -->
      <view class="v2-settings__card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.notifPrefTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.notifPrefHint') }}</text>
          </view>
        </view>
        <view v-if="prefState === 'loading'" class="v2-settings__pref-state">{{ t('mini.tpl.loading-2') }}</view>
        <view v-else-if="prefState === 'error'" class="v2-settings__pref-state v2-settings__pref-state--error" @tap="loadPreferences">
          {{ prefError }} {{ t('mini.tpl.tap-to-retry') }}
        </view>
        <template v-else>
          <view
            v-for="kind in NOTIFICATION_KINDS"
            :key="kind.value"
            class="v2-settings__switch-row feige-press"
            @tap="() => toggleNotificationKind(kind.value)"
          >
            <view class="v2-settings__option-main">
              <text class="v2-settings__option-label">{{ kind.label }}</text>
            </view>
            <view class="v2-settings__switch" :class="{ 'v2-settings__switch--on': !mutedKinds.has(kind.value) }">
              <view class="v2-settings__switch-knob" />
            </view>
          </view>
        </template>
      </view>
      <!-- ══════ 业务芯 end ══════ -->

      <!-- 法律与账号：用户协议/隐私政策/账号注销入口。
           协议内容待法务审阅后接入正式页面；账号注销已接 DELETE /api/v2/auth/account
           （两步确认 + 服务端软删 + 会话全撤 + 审计日志）。 -->
      <view class="v2-settings__card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.legalTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.legalHint') }}</text>
          </view>
        </view>
        <view class="v2-settings__option feige-press" @tap="openAgreement('USER_AGREEMENT')">
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ t('mini.settings.userAgreement') }}</text>
          </view>
          <view class="feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="v2-settings__option feige-press" @tap="openAgreement('PRIVACY_POLICY')">
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label">{{ t('mini.settings.privacyPolicy') }}</text>
          </view>
          <view class="feige-i feige-i-chevron-grayLight" />
        </view>
        <view class="v2-settings__option feige-press" @tap="handleDeleteAccount">
          <view class="v2-settings__option-main">
            <text class="v2-settings__option-label" style="color: var(--feige-danger-text)">{{ t('mini.settings.deleteAccount') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.deleteAccountHint') }}</text>
          </view>
          <view class="feige-i feige-i-chevron-grayLight" />
        </view>
      </view>

      <!-- 协议同意记录（V-20）：已同意版本一览；当前 PUBLISHED 版本未同意时可就地再同意 -->
      <view class="v2-settings__card">
        <view class="v2-settings__card-heading">
          <view class="v2-settings__option-main">
            <text class="v2-settings__card-title">{{ t('mini.settings.consentTitle') }}</text>
            <text class="v2-settings__option-hint">{{ t('mini.settings.consentHint') }}</text>
          </view>
        </view>
        <text v-if="consentState === 'loading'" class="v2-settings__option-hint">{{ t('mini.common.loading') }}</text>
        <text
          v-else-if="consentState === 'error'"
          class="v2-settings__consent-error feige-press"
          @tap="loadConsents"
        >{{ consentError }} {{ t('mini.tpl.tap-to-retry') }}</text>
        <template v-else>
          <view v-for="doc in requiredConsents" :key="doc.docKey" class="v2-settings__option">
            <view class="v2-settings__option-main">
              <text class="v2-settings__option-label">{{ doc.name }}</text>
              <text class="v2-settings__option-hint">
                {{ t('mini.settings.consentVersion', { version: doc.version, status: isConsented(doc) ? t('mini.settings.consentAgreed') : t('mini.settings.consentNotAgreed') }) }}
              </text>
            </view>
            <view
              v-if="!isConsented(doc)"
              class="v2-settings__consent-action feige-press"
              :class="{ 'v2-settings__consent-action--busy': consentBusyDoc === doc.docKey }"
              @tap="agreeConsent(doc)"
            >
              <text>{{ consentBusyDoc === doc.docKey ? t('mini.tpl.saving') : t('mini.settings.consentAction') }}</text>
            </view>
            <view v-else class="feige-i feige-i-check-indigo v2-settings__check" />
          </view>
          <text v-if="myConsents.length === 0" class="v2-settings__option-hint">{{ t('mini.settings.consentEmpty') }}</text>
          <view
            v-for="record in myConsents"
            :key="`${record.docKey}@${record.version}`"
            class="v2-settings__option"
          >
            <view class="v2-settings__option-main">
              <text class="v2-settings__option-label">{{ record.docKey }} · {{ record.version }}</text>
              <text class="v2-settings__option-hint">{{ formatDateTime(record.consentedAt) }}</text>
            </view>
          </view>
        </template>
      </view>

      <!-- ══════ 底部壳（低代码可配区） start ══════ -->
      <button class="v2-settings__save feige-press" :disabled="phase === 'submitting'" @tap="save">
        {{ phase === 'submitting' ? t('mini.tpl.saving') : t('mini.tpl.save-settings') }}
      </button>
      <text v-if="saveError" class="v2-settings__save-error">{{ saveError }}</text>
      <text v-else-if="savedAt" class="v2-settings__saved">{{ t('mini.tpl.saved-2') }} {{ formatDateTime(savedAt) }}</text>

      <!-- 退出登录：危险操作区，二次确认后清会话 -->
      <view v-if="sessionStore.authenticated" class="v2-settings__logout-zone">
        <button class="v2-settings__logout feige-press" :disabled="loggingOut" @tap="handleLogout">
          {{ loggingOut ? t('mini.tpl.signing-out') : t('mini.tpl.sign-out') }}
        </button>
      </view>
      <!-- ══════ 底部壳 end ══════ -->
    </view>
  </view>
  </LowcodeShell>
</template>

<script setup lang="ts">

/**
 * V2 平行实现：隐私设置（/api/v2/profile-privacy）。
 * 契约事实：directMessagePolicy 的执行点在私信 open/send，NONE 对已存在会话同样生效——
 * 页面如实写进选项提示，不做"仅对新会话生效"的弱化描述。
 * 保存是全量 upsert（读-合并-写由服务端保证，客户端提交完整表单而不是单字段补丁）。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import {
  getProfilePrivacy,
  logout,
  updateProfilePrivacy,
  deleteAccount,
  listConsentsRequired,
  listMyConsents,
  recordConsent,
  type ConsentRecord,
  type ConsentRequiredDocument,
} from '../../services/api/identity'
import { getNotificationPreferences, updateNotificationPreferences, type NotificationPreferenceKind } from '../../services/api/content'
import { apiClient, createTaroTokenStore } from '../../services/api/client'
// 登录优化批次：登出抑制唯一出口——settings 登出/注销后不得被无感自动签回。
import { markLoggedOut } from '../../services/auth/silent-login'
// R-15 第三刀：登出后 reset session（与 auth 页同口径；token 清理由既有 token store 封装负责）。
import { useSessionStore } from '../../stores/session'
import { useFontScale, useTheme, type FontScale, type ThemeMode } from '../../shared/theme'
import type { SkinId, SkinPaletteId } from '../../shared/ui-skins'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
// 提交反馈统一通道（B 包收尾）：showLoading(mask) → fn → finally hideLoading 兜底。
import { withSubmitFeedback } from '../../shared/toast'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import type { MiniLocale } from '../../i18n'
// R-15 第一刀：语言切换经 Pinia locale store（与 i18n 同源、无第二份 locale/storage）。
import { useLocaleStore } from '../../stores/locale'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.settings')

/**
 * 语言切换（R-12）：四语言即时生效并持久化。
 * 语言名是母语自称（proper label），不参与翻译——env 门禁要求 en-US 无 CJK，
 * 所以标签不放进语言包，硬编码为各自语言的原生写法。
 */
const LOCALE_OPTIONS: ReadonlyArray<{ value: MiniLocale; label: string }> = [
  { value: 'zh-CN', label: t('mini.tpl.text') },
  { value: 'zh-TW', label: t('mini.tpl.text-2') },
  { value: 'en-US', label: 'English' },
  { value: 'ja-JP', label: t('mini.tpl.text-3') },
]
const localeStore = useLocaleStore()
const activeLocale = computed(() => localeStore.current)
const { pageMetaStyle: feigeFontScaleMeta, fontScale, setFontScale } = useFontScale()
const tokenStore = createTaroTokenStore()
const sessionStore = useSessionStore()

type PrivacyForm = {
  directMessagePolicy: 'EVERYONE' | 'VERIFIED_ONLY' | 'FOLLOWERS_ONLY' | 'NONE'
  showFollowingList: boolean
  showFavoritesList: boolean
  showWalletEntry: boolean
  allowSearchIndexing: boolean
  showCampusBadge: boolean
}

const DM_OPTIONS = [
  { value: 'EVERYONE', label: t('mini.tpl.everyone'), hint: t('mini.tpl.any-student-on-campus-can-dm-me') },
  { value: 'VERIFIED_ONLY', label: t('mini.tpl.verified-only'), hint: t('mini.tpl.only-verified-students-can-dm-me') },
  { value: 'FOLLOWERS_ONLY', label: t('mini.tpl.following-only'), hint: t('mini.tpl.only-students-i-follow-can-dm-me') },
  { value: 'NONE', label: t('mini.tpl.dms-off'), hint: t('mini.tpl.no-one-can-start-a-conversation-existing-ones-st') },
] as const

const THEME_OPTIONS: ReadonlyArray<{ value: ThemeMode; label: string }> = [
  { value: 'system', label: t('mini.tpl.follow-system') },
  { value: 'light', get label() { return t('mini.enums.data.light') } },
  { value: 'dark', get label() { return t('mini.enums.data.dark') } },
]

const FONT_OPTIONS: ReadonlyArray<{ value: FontScale; label: string; samplePx: number }> = [
  { value: 'sm', get label() { return t('mini.tpl.font-small') }, samplePx: 12 },
  { value: 'md', label: t('mini.tpl.standard'), samplePx: 14 },
  { value: 'lg', get label() { return t('mini.tpl.font-large') }, samplePx: 16 },
  { value: 'xl', label: t('mini.tpl.extra-large'), samplePx: 18 },
  { value: 'xxl', label: t('mini.tpl.huge'), samplePx: 20 },
]

const TOGGLES = [
  { key: 'showFollowingList', label: t('mini.tpl.publicize-my-following-list') },
  // showFavoritesList 不在此列出：收藏夹接口只对本人开放，全仓没有任何"他人查看我的收藏"的出口，
  // 摆一个永不生效的开关等于给用户假承诺（P1-32）。等公开收藏出口落地再连 UI 一起接。
  { key: 'showWalletEntry', label: t('mini.tpl.publicize-wallet-entry') },
  { key: 'allowSearchIndexing', label: t('mini.tpl.allow-being-found-in-search') },
  { key: 'showCampusBadge', label: t('mini.tpl.show-campus-badge') },
] as const

const state = ref<PagePhase>('loading')
const phase = computed(() => state.value)
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const saveError = ref('')
const savedAt = ref('')
const form = reactive<PrivacyForm>({
  directMessagePolicy: 'EVERYONE',
  showFollowingList: true,
  showFavoritesList: false,
  showWalletEntry: true,
  allowSearchIndexing: true,
  showCampusBadge: true,
})
const { mode, setTheme, skinId, skinLocked, setSkin: setSkinPreference, skins: SKINS, paletteId, setPalette, palettes: PALETTES } = useTheme()
const activeThemeLabel = computed(() => THEME_OPTIONS.find((option) => option.value === mode.value)?.label ?? t('mini.tpl.follow-system'))
const activeSkinLabel = computed(() => t(SKINS.find((skin) => skin.id === skinId.value)?.labelKey ?? 'mini.settings.skinThreads'))

function chooseSkin(value: SkinId): void {
  // 后台强制模式下设置页只做展示：用户改不动，管理员解除强制后恢复本地偏好。
  if (skinLocked.value) return
  setSkinPreference(value)
}

const activeSkinPreview = computed(() => SKINS.find((skin) => skin.id === skinId.value)?.preview)
const currentPaletteLabel = computed(() => t(PALETTES.find((item) => item.id === paletteId.value)?.labelKey ?? 'mini.settings.paletteHoney'))

/** 色板缩略图：跟随主题（honey）没有自己的颜色，直接用当前主题的主色，避免显示一块"假色"。 */
function paletteSwatch(palette: { id: string; preview: { accent: string; soft: string } | null }): { accent: string; soft: string } {
  if (palette.preview) return palette.preview
  return {
    accent: activeSkinPreview.value?.accent ?? '#9A5B00',
    soft: activeSkinPreview.value?.bg ?? '#FFF7DE',
  }
}

function choosePalette(value: SkinPaletteId): void {
  if (skinLocked.value || skinId.value === 'threads') return
  setPalette(value)
}

function chooseTheme(value: ThemeMode): void {
  setTheme(value)
}

const activeFontLabel = computed(() => FONT_OPTIONS.find((option) => option.value === fontScale.value)?.label ?? t('mini.tpl.standard'))

function chooseFont(value: FontScale): void {
  setFontScale(value)
}

// ---------- 通知退订（论坛 B9）：服务端即时保存的全量替换，与隐私表单的统一保存分离 ----------

/** 可退订类型与文案：与契约 NotificationPreferenceKind 值域一一对应，服务端拒绝事务和系统通知退订。 */
const NOTIFICATION_KINDS: ReadonlyArray<{ value: NotificationPreferenceKind; label: string }> = [
  { value: 'COMMENT', get label() { return t('mini.enums.data.comment') } },
  { value: 'REPLY', label: t('mini.common.replyAction') },
  { value: 'LIKE', get label() { return t('mini.enums.data.like') } },
  { value: 'COLLECT', label: t('mini.common.favorite') },
  { value: 'REPOST', get label() { return t('mini.enums.data.repost') } },
  { value: 'FOLLOW', label: t('mini.common.followingLabel') },
  { value: 'MENTION', label: t('mini.tpl.mentions') },
  { value: 'secondhand.price.drop.subscribed', get label() { return t('mini.settings.notifSecondhandPriceDrop') } },
  { value: 'secondhand.sale.restock', get label() { return t('mini.settings.notifSecondhandRestock') } },
]

const prefState = ref<PagePhase>('loading')
const prefError = ref('')
/** 会话内退订事实：kind → 已退订。开关语义 = 接收该类通知（与 mutedKinds 相反）。 */
const mutedKinds = reactive(new Set<NotificationPreferenceKind>())
/** 全量替换 PUT 的在途标志：latest-wins 重发循环的唯一写入口（D-FA-081）。 */
let prefWriteInFlight = false

async function loadPreferences(): Promise<void> {
  prefState.value = 'loading'
  prefError.value = ''
  try {
    const preference = await getNotificationPreferences()
    mutedKinds.clear()
    for (const kind of preference.mutedKinds) mutedKinds.add(kind)
    prefState.value = 'success'
  } catch (cause) {
    prefError.value = describePageError(cause, t('mini.tpl.failed-to-load-notification-preferences')).text
    prefState.value = 'error'
  }
}

async function toggleNotificationKind(kind: NotificationPreferenceKind): Promise<void> {
  if (prefState.value !== 'success') return
  const wasMuted = mutedKinds.has(kind)
  if (wasMuted) mutedKinds.delete(kind)
  else mutedKinds.add(kind)
  // 全量替换 PUT 的乱序竞态（fullaudit-20261006 D-FA-081）：两个 kind 快速切换时，
  // 后到服务端的旧快照会覆盖新状态，最后一次切换被静默丢掉。latest-wins：已有写入
  // 在途就不另发（本次点击的乐观翻面已生效）；在途回来后比对服务端投影与当前集合
  // ——不一致（期间有过切换）就以最新集合重发，直到收敛。服务端投影只在收敛时
  // 落地，过期投影绝不覆盖用户在途的切换。
  if (prefWriteInFlight) return
  prefWriteInFlight = true
  try {
    for (;;) {
      const snapshot = [...mutedKinds]
      const saved = await updateNotificationPreferences({ mutedKinds: snapshot })
      const converged = saved.mutedKinds.length === mutedKinds.size
        && saved.mutedKinds.every((entry) => mutedKinds.has(entry))
      if (converged) {
        mutedKinds.clear()
        for (const entry of saved.mutedKinds) mutedKinds.add(entry)
        break
      }
    }
  } catch (cause) {
    // 失败不回滚乐观态（它可能含在途期间的新切换）：toast 后拉服务端事实重同步 UI。
    feigeToast(errorTextOf(cause, t('mini.tpl.save-failed-settings-did-not-apply')))
    try {
      const preference = await getNotificationPreferences()
      mutedKinds.clear()
      for (const entry of preference.mutedKinds) mutedKinds.add(entry)
    } catch {
      // 重同步也失败：保持当前乐观态，下一次切换会带着全量集合重写
    }
  } finally {
    prefWriteInFlight = false
  }
}

function fillFromServer(value: Partial<PrivacyForm> & Record<string, unknown>): void {
  form.directMessagePolicy = value.directMessagePolicy ?? 'EVERYONE'
  form.showFollowingList = value.showFollowingList ?? true
  form.showFavoritesList = value.showFavoritesList ?? false
  form.showWalletEntry = value.showWalletEntry ?? true
  form.allowSearchIndexing = value.allowSearchIndexing ?? true
  form.showCampusBadge = value.showCampusBadge ?? true
}

// ---------- 协议同意记录（V-20）：账号级事实 + 版本升级后再同意 ----------

const consentState = ref<'idle' | 'loading' | 'error' | 'ready'>('idle')
const consentError = ref('')
const myConsents = ref<ConsentRecord[]>([])
const requiredConsents = ref<ConsentRequiredDocument[]>([])
/** 正在提交再同意的 docKey（同一时刻只允许一条，防连点重复 POST）。 */
const consentBusyDoc = ref('')

async function loadConsents(): Promise<void> {
  consentState.value = 'loading'
  consentError.value = ''
  try {
    const [records, required] = await Promise.all([listMyConsents(), listConsentsRequired()])
    myConsents.value = records
    requiredConsents.value = required
    consentState.value = 'ready'
  } catch (cause) {
    consentError.value = errorTextOf(cause, t('mini.settings.consentError'))
    consentState.value = 'error'
  }
}

/** 该协议当前已同意的版本（列表按同意时间倒序，第一条即最新）。 */
function consentedVersionOf(docKey: string): string | null {
  return myConsents.value.find((record) => record.docKey === docKey)?.version ?? null
}

function isConsented(doc: ConsentRequiredDocument): boolean {
  return consentedVersionOf(doc.docKey) === doc.version
}

/** 版本升级后再同意：以服务端当前 PUBLISHED 版本提交，成功后回源刷新记录。 */
async function agreeConsent(doc: ConsentRequiredDocument): Promise<void> {
  if (consentBusyDoc.value !== '') return
  consentBusyDoc.value = doc.docKey
  try {
    await recordConsent({ docKey: doc.docKey, version: doc.version })
    feigeToast(t('mini.settings.consentSaved'), { icon: 'success' })
    await loadConsents()
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.settings.consentError')))
  } finally {
    consentBusyDoc.value = ''
  }
}

// ---------- 法律与账号：跳转协议展示页（V109 公开读接口） ----------

/**
 * 跳转协议展示页：docKey 透传，页面走 GET /api/v2/agreements/{docKey} 公开读。
 * 404（未发布）时协议页自带"暂未发布"空态，这里不预判。
 */
function openAgreement(docKey: 'USER_AGREEMENT' | 'PRIVACY_POLICY'): void {
  void Taro.navigateTo({ url: `/v2/pages/agreement/index?docKey=${docKey}` }).catch(() => undefined)
}

/**
 * 账号注销：两步确认（第一步告知后果，第二步输入"确认注销"才提交），调 DELETE /api/v2/auth/account。
 * 成功后服务端已软删账号 + 撤销全部会话 + 当前 token 立即失效；客户端清 token/缓存并 reLaunch 到登录页。
 */
const deletingAccount = ref(false)

async function handleDeleteAccount(): Promise<void> {
  if (deletingAccount.value) return
  // 第一步：告知后果
  const warned = await Taro.showModal({
    title: t('mini.settings.deleteAccount'),
    content: t('mini.settings.deleteAccountWarn'),
    confirmText: t('mini.settings.deleteAccountContinue'),
    cancelText: t('mini.settings.deleteAccountReconsider'),
    confirmColor: '#ed4956',
  }).catch(() => ({ confirm: false, cancel: true } as { confirm: boolean; cancel: boolean }))
  if (!warned.confirm) return
  // 第二步：二次确认（危险操作双闸）
  const confirmed = await Taro.showModal({
    title: t('mini.settings.deleteAccountFinalTitle'),
    content: t('mini.settings.deleteAccountFinalContent'),
    confirmText: t('mini.settings.deleteAccountConfirm'),
    cancelText: t('mini.settings.deleteAccountCancel'),
    confirmColor: '#ed4956',
  }).catch(() => ({ confirm: false, cancel: true } as { confirm: boolean; cancel: boolean }))
  if (!confirmed.confirm) return
  deletingAccount.value = true
  try {
    await deleteAccount('用户主动在设置页申请注销')
    feigeToast(t('mini.settings.deleteAccountSuccess'), { icon: 'success' })
  } catch (cause) {
    deletingAccount.value = false
    await Taro.showModal({
      title: t('mini.settings.deleteAccountFailedTitle'),
      content: cause instanceof Error ? cause.message : t('mini.settings.deleteAccountFailedFallback'),
      showCancel: false,
      confirmText: t('mini.settings.gotIt'),
    }).catch(() => undefined)
    return
  } finally {
    // 即使 API 失败也清登录态——服务端注销成功后 token 已失效；失败时清掉让用户重新登录是安全侧的选择
  }
  // 注销即抑制无感重登：否则 auth 页 onMounted 的静默尝试会立刻给用户签回一个新账号
  markLoggedOut()
  tokenStore.clear()
  sessionStore.reset()
  apiClient.clearCache()
  // 与 auth 登出口径一致：注销即清本地搜索历史，避免新账号继承上一账号的搜索词
  try { Taro.removeStorageSync('v2_search_history') } catch { /* 存储不可用静默 */ }
  void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => undefined)
}

async function load(): Promise<void> {
  state.value = 'loading'
  errorText.value = ''
  try {
    const current = await getProfilePrivacy()
    fillFromServer(current as unknown as Record<string, unknown>)
    state.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.tpl.failed-to-load-privacy-settings'))
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function save(): Promise<void> {
  if (state.value === 'submitting') return
  state.value = 'submitting'
  saveError.value = ''
  try {
    // 提交反馈统一通道：showLoading(mask) 防双击，finally hideLoading 兜底（toast 在 await 后弹）
    const saved = await withSubmitFeedback(() => updateProfilePrivacy({ ...form }))
    // 回填服务端合并投影：服务端可能对脏值/未知枚举归一化或改写，本地表单必须以服务端事实为准，避免下次保存用本地旧值重写
    fillFromServer(saved)
    savedAt.value = saved.updatedAt ?? new Date().toISOString()
    state.value = 'success'
  } catch (cause) {
    saveError.value = errorTextOf(cause, t('mini.tpl.save-failed-settings-did-not-apply-you-can-retry'))
    state.value = 'success'
  }
}

// ---------- 退出登录：二次确认 → 撤销服务端会话 → 清 token+缓存 → reLaunch 到 auth ----------
const loggingOut = ref(false)

function goNotificationSettings(): void {
  void Taro.navigateTo({ url: '/v2/pages/notification-settings/index' }).catch(() => undefined)
}

function goSchoolSanctions(): void {
  void Taro.navigateTo({ url: '/v2/pages/sanctions/index' }).catch(() => undefined)
}

async function handleLogout(): Promise<void> {
  if (loggingOut.value) return
  const confirmed = await Taro.showModal({
    get title() { return t('mini.enums.data.sign-out') },
    get content() { return t('mini.enums.data.you-will-need-to-sign-in-again-sign-out') },
    get confirmText() { return t('mini.enums.data.exit') },
    confirmColor: '#ed4956',
  }).catch(() => ({ confirm: false, cancel: true } as { confirm: boolean; cancel: boolean }))
  if (!confirmed.confirm) return
  loggingOut.value = true
  try {
    await logout({ scope: 'CURRENT_SESSION' }, { skipRetry: true }).catch(() => undefined)
  } finally {
    // 登出即抑制无感重登：reLaunch 到 auth 页后 onMounted 的静默尝试必须被拦下，
    // 否则用户点"退出登录"会被服务端直接签回（S1 语义延伸到 settings 路径）。
    markLoggedOut()
    tokenStore.clear()
    sessionStore.reset()
    apiClient.clearCache()
    // 与 auth 登出口径一致：搜索历史存本地 storage，退出时一并清掉，避免下个账号看到上一账号的搜索词
    try { Taro.removeStorageSync('v2_search_history') } catch { /* 存储不可用静默 */ }
    // reLaunch 清掉整个页面栈：避免返回时看到"已退出但页面还是旧账号"的残留态
    void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => undefined)
  }
}

defineExpose({
  state,
  errorText,
  saveError,
  savedAt,
  form,
  fontScale,
  chooseFont,
  prefState,
  prefError,
  mutedKinds,
  load,
  loadPreferences,
  toggleNotificationKind,
  consentState,
  consentError,
  myConsents,
  requiredConsents,
  consentBusyDoc,
  loadConsents,
  agreeConsent,
  consentedVersionOf,
  isConsented,
  save,
})

onMounted(() => {
  // R-15 第三刀：只读同步登录态（token 仍只在既有 storage 封装里）；用于退出入口的登录态渲染。
  sessionStore.syncFromStorage()
  void load()
  void loadPreferences()
  void loadConsents()
})
</script>

<style lang="scss">
.v2-settings {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-bg);
  color: var(--feige-text);
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));

  &__phase { padding: 160rpx 0; text-align: center; color: var(--feige-text-secondary); &--error { color: var(--feige-danger-text); } }
  &__body { padding: 24rpx 28rpx 0; display: flex; flex-direction: column; gap: 32rpx; }
  &__card {
    background: transparent;
    border: 0;
    border-radius: 0;
    box-shadow: none;
    padding: 8rpx 0;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
  }
  &__card-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 16rpx; }
  &__card-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); margin-bottom: 8rpx; }
  &__theme-state { flex-shrink: 0; color: var(--feige-text-secondary); font-size: calc(24rpx * var(--feige-font-scale, 1)); padding-top: 6rpx; }
  &__option {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 18rpx 16rpx;
    border-radius: var(--feige-radius-md);
    border: 0;
    &--active {
      background: var(--feige-surface-muted);
    }
  }
  &__option-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4rpx; }
  &__option-label { font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
  &__option-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__check { width: 32rpx; height: 32rpx; flex-shrink: 0; }
  /* V-20 再同意按钮：小胶囊；提交中降透明度并挡住连点（逻辑侧另有 consentBusyDoc 闸） */
  &__consent-action {
    flex-shrink: 0;
    padding: 10rpx 26rpx;
    border-radius: var(--feige-radius-full);
    background: var(--feige-primary-soft);
    text { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-primary); }
    &--busy { opacity: 0.6; }
  }
  &__consent-error { display: block; padding: 8rpx 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__chevron { width: 32rpx; height: 32rpx; flex-shrink: 0; color: var(--feige-text-secondary); }
  &__theme-options { display: flex; gap: 16rpx; margin-top: 8rpx; }
  &__theme-option {
    flex: 1;
    min-width: 0;
    padding: 12rpx;
    border-radius: var(--feige-radius-md);
    border: 0;
    background: var(--feige-surface-muted);
    &--active { background: var(--feige-surface-muted); box-shadow: inset 0 0 0 2rpx var(--feige-text); }
  }
  &__theme-preview {
    height: 96rpx;
    border-radius: var(--feige-radius-sm);
    padding: 14rpx;
    display: flex;
    flex-direction: column;
    gap: 8rpx;
    background: rgba(0, 0, 0, 0.05);
    &--dark { background: rgba(0, 0, 0, 0.85); }
    &--system { background: linear-gradient(135deg, rgba(0, 0, 0, 0.05) 0 50%, rgba(0, 0, 0, 0.85) 50% 100%); }
  }
  &__preview-bar { width: 42rpx; height: 10rpx; border-radius: var(--feige-radius-full); background: rgba(128, 128, 128, 0.6); }
  &__preview-line { width: 58%; height: 8rpx; border-radius: var(--feige-radius-full); background: rgba(128, 128, 128, 0.5); opacity: .65; &--long { width: 82%; opacity: .9; } }
  &__theme-label-row { display: flex; align-items: flex-start; gap: 6rpx; margin-top: 10rpx; }
  &__theme-label { flex: 1; min-width: 0; color: var(--feige-text); font-size: calc(24rpx * var(--feige-font-scale, 1)); white-space: nowrap; }
  &__skin-options { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16rpx; margin-top: 8rpx; }
  &__skin-option {
    min-width: 0;
    padding: 12rpx;
    border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted);
    &--active { box-shadow: inset 0 0 0 2rpx var(--feige-text); }
  }
  /* 预览缩略图的三色由皮肤定义（与 ui-skins 同一份数据），这里只管布局 */
  &__skin-preview { height: 96rpx; border-radius: var(--feige-radius-sm); padding: 12rpx; box-sizing: border-box; }
  &__skin-card { height: 100%; border-radius: 12rpx; padding: 10rpx; box-sizing: border-box; display: flex; flex-direction: column; gap: 6rpx; }
  &__skin-dot { width: 34rpx; height: 8rpx; border-radius: var(--feige-radius-full); opacity: .9; }
  &__skin-line { width: 62%; height: 6rpx; border-radius: var(--feige-radius-full); opacity: .55; }
  &__skin-pill { margin-top: auto; width: 46rpx; height: 12rpx; border-radius: var(--feige-radius-full); }
  /* 配色：横排小色板，只换强调色不动页底，所以色板用"浅底 + 主色点"表达层级 */
  &__palette { margin-top: 22rpx; padding-top: 18rpx; border-top: 2rpx solid var(--feige-divider-color, rgba(0, 0, 0, 0.06)); }
  &__palette-head { display: flex; align-items: center; justify-content: space-between; gap: 12rpx; }
  &__palette-options { display: flex; gap: 12rpx; margin-top: 12rpx; }
  &__palette-option {
    flex: 1;
    min-width: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8rpx;
    padding: 10rpx 4rpx;
    border-radius: var(--feige-radius-md);
    &--active { box-shadow: inset 0 0 0 2rpx var(--feige-text); }
  }
  &__palette-swatch { width: 56rpx; height: 56rpx; border-radius: var(--feige-radius-full); display: flex; align-items: center; justify-content: center; }
  &__palette-dot { width: 28rpx; height: 28rpx; border-radius: var(--feige-radius-full); }
  &__palette-label { color: var(--feige-text-secondary); font-size: calc(20rpx * var(--feige-font-scale, 1)); text-align: center; }
  &__font-options { display: flex; gap: 12rpx; margin-top: 8rpx; }
  &__font-option {
    flex: 1;
    min-width: 0;
    padding: 16rpx 4rpx 12rpx;
    border-radius: var(--feige-radius-md);
    border: 0;
    background: var(--feige-surface-muted);
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8rpx;
    &--active { box-shadow: inset 0 0 0 2rpx var(--feige-text); }
  }
  &__font-sample { color: var(--feige-text); font-weight: 600; line-height: 1.2; }
  &__pref-state { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); padding: 8rpx 0;
    &--error { color: var(--feige-danger-text); }
  }
  &__switch-row {
    display: flex;
    align-items: center;
    gap: 16rpx;
    padding: 18rpx 0;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    &:last-child { border-bottom: none; }
  }
  &__switch {
    width: 88rpx;
    height: 50rpx;
    border-radius: var(--feige-radius-full);
    background: var(--feige-border-strong);
    padding: 4rpx;
    box-sizing: border-box;
    flex-shrink: 0;
    transition: background-color 180ms ease;
  }
  &__switch--on { background: var(--feige-cta); }
  &__switch-knob {
    width: 42rpx;
    height: 42rpx;
    border-radius: 50%;
    background: var(--feige-switch-knob);
    box-shadow: 0 2rpx 6rpx rgba(0, 0, 0, 0.2);
    transition: transform 180ms var(--feige-ease, ease);
  }
  &__switch--on &__switch-knob { transform: translateX(38rpx); }
  &__save {
    height: 84rpx;
    line-height: 84rpx;
    background: var(--feige-cta);
    color: var(--feige-on-cta);
    border: 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
  &__save-error { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__saved { text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__logout-zone { margin-top: 24rpx; padding-top: 32rpx; border-top: var(--feige-divider-width) solid var(--feige-divider-color); }
  &__logout {
    height: 84rpx;
    line-height: 84rpx;
    background: transparent;
    color: var(--feige-danger-text);
    border: 2rpx solid var(--feige-danger);
    border-radius: var(--feige-radius-full);
    font-size: calc(28rpx * var(--feige-font-scale, 1));
    font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-danger-bg); }
    &[disabled] { opacity: 0.5; color: var(--feige-danger-text); border-color: var(--feige-danger-text); }
  }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
}
</style>
