<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-auth">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadSession" />

    <!-- 未登录（empty）：登录/注册表单。submitting 也停在本面板（按钮已 disabled），
         不能落进已登录分支——否则登录期间会闪现一张 currentUser 为空的"已登录"空壳卡片。 -->
    <view v-else-if="state === 'empty' || state === 'submitting'" class="v2-auth__panel">
      <view class="v2-auth__brand">
        <view class="v2-auth__brand-mark">
          <view class="feige-i feige-i-send-white v2-auth__brand-glyph" />
        </view>
        <text class="v2-auth__title">{{ mode === 'login' ? t('mini.tpl.sign-in-to-feige-campus') : t('mini.tpl.join-feige-campus') }}</text>
        <text class="v2-auth__subtitle">{{ t('mini.auth.subtitle') }}</text>
      </view>
      <view class="feige-card v2-auth__form-card">
        <view
          v-if="!feigeWeappRuntime && mode !== 'recover'"
          class="v2-auth__mode-tabs"
        >
          <text
            class="v2-auth__mode-tab feige-press"
            :class="{ 'v2-auth__mode-tab--active': mode === 'login' }"
            @tap="switchMode('login')"
          >{{ t('mini.auth.loginTab') }}</text>
          <text
            class="v2-auth__mode-tab feige-press"
            :class="{ 'v2-auth__mode-tab--active': mode === 'register' }"
            @tap="switchMode('register')"
          >{{ t('mini.auth.registerTab') }}</text>
        </view>
        <text
          v-else-if="mode === 'recover'"
          class="v2-auth__mode-tab v2-auth__mode-tab--active feige-press"
          @tap="switchMode('login')"
        >{{ t('mini.auth.backToLogin') }}</text>
        <view class="v2-auth__phw">
          <input v-if="credentialFormVisible" v-model="identifier"
            placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-auth__input"
            :placeholder="t('mini.auth.accountPlaceholder')"
          />
        </view>
        <view class="v2-auth__phw">
          <input v-if="credentialFormVisible" v-model="credential"
            placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-auth__input"
            :password="true"
            :placeholder="t('mini.auth.passwordPlaceholder')"
          />
        </view>
        <!-- 图形验证码（V71，登录必填）：一次性，答错或提交失败后点图重拉 -->
        <view
          v-if="credentialFormVisible"
          class="v2-auth__captcha"
        >
          <view class="v2-auth__phw v2-auth__phw--captcha">
            <input v-model="captchaCode" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-auth__input v2-auth__captcha-input"
              :maxlength="8"
              :placeholder="t('mini.auth.captchaPlaceholder')"
            />
          </view>
          <image
            v-if="captcha !== null"
            class="v2-auth__captcha-image"
            :src="captcha.imagePngDataUrl"
            mode="aspectFill"
            @tap="loadCaptcha"
          />
          <view
            v-else
            class="v2-auth__captcha-image v2-auth__captcha-loading"
            @tap="loadCaptcha"
          >…</view>
        </view>
        <button
          v-if="credentialFormVisible"
          class="v2-auth__primary feige-press"
          :disabled="isSubmitting || !canLogin"
          @tap="handleLogin"
        >{{ isSubmitting ? t('mini.common.signingIn') : t('mini.tpl.login') }}</button>
        <text
          v-if="credentialFormVisible"
          class="v2-auth__forgot feige-press"
          @tap="switchMode('recover')"
        >{{ t('mini.auth.forgotPassword') }}</text>
        <!-- 微信登陆（V56，weapp 的唯一入口）：静默尝试没命中老客时，需要用户授权手机号 -->
        <button
          v-if="feigeWeappRuntime && mode === 'login'"
          class="v2-auth__wechat-btn feige-press"
          :disabled="wechatBusy"
          open-type="getPhoneNumber"
          @getphonenumber="onWechatPhone"
        >{{ wechatBusy ? t('mini.common.signingIn') : (wechatNeedPhone ? t('mini.tpl.quick-login-with-wechat-phone') : t('mini.tpl.one-tap-wechat-login')) }}</button>

        <!-- 忘记密码（V72）：手机号+全名+验证码 → 密保作答 → 重置 -->
        <template v-if="mode === 'recover'">
          <text class="v2-auth__section">{{ t('mini.auth.step1') }}</text>
          <view class="v2-auth__phw">
            <input v-model="recoverForm.phone" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-auth__input"
              type="number"
              :maxlength="15"
              :placeholder="t('mini.auth.phonePlaceholder')"
            />
          </view>
          <view class="v2-auth__phw">
            <input v-model="recoverForm.fullName" placeholder-class="feige-ph"
              cursor-spacing="20"
              class="v2-auth__input"
              :maxlength="64"
              :placeholder="t('mini.auth.realNamePlaceholder')"
            />
          </view>
          <view class="v2-auth__captcha">
            <view class="v2-auth__phw v2-auth__phw--captcha">
              <input v-model="recoverCaptchaCode" placeholder-class="feige-ph"
                cursor-spacing="20"
                class="v2-auth__input v2-auth__captcha-input"
                :maxlength="8"
                :placeholder="t('mini.auth.captchaPlaceholder')"
              />
            </view>
            <image
              v-if="recoverCaptcha !== null"
              class="v2-auth__captcha-image"
              :src="recoverCaptcha.imagePngDataUrl"
              mode="aspectFill"
              @tap="loadRecoverCaptcha"
            />
            <view
              v-else
              class="v2-auth__captcha-image v2-auth__captcha-loading"
              @tap="loadRecoverCaptcha"
            >…</view>
          </view>
          <button
            class="v2-auth__primary feige-press"
            :disabled="recoverBusy"
            @tap="handleRecoverChallenge"
          >{{ recoverBusy ? t('mini.tpl.verifying') : t('mini.tpl.get-security-questions') }}</button>

          <template v-if="recoverChallenge !== null">
            <text class="v2-auth__section">{{ t('mini.tpl.step-2-answer-all-security-questions-after') }} {{ recoverChallenge.maxAttempts }} {{ t('mini.tpl.wrong-answers-restart') }}</text>
            <view
              v-for="question in recoverChallenge.questions"
              :key="question.key"
              class="v2-auth__field"
            >
              <text class="v2-auth__field-label">{{ question.label }}</text>
              <input v-model="recoverAnswers[question.key]" placeholder-class="feige-ph"
                cursor-spacing="20"
                class="v2-auth__input"
                :maxlength="64"
                :placeholder="t('mini.tpl.answer-placeholder', { label: question.label })"
              />
            </view>
            <view class="v2-auth__phw">
              <input v-model="recoverNewPassword" placeholder-class="feige-ph"
                cursor-spacing="20"
                class="v2-auth__input"
                type="text"
                :password="true"
                :maxlength="72"
                :placeholder="t('mini.auth.newPasswordPlaceholder')"
              />
            </view>
            <button
              class="v2-auth__primary feige-press"
              :disabled="recoverBusy"
              @tap="handleRecoverReset"
            >{{ recoverBusy ? t('mini.tpl.resetting') : t('mini.tpl.reset-password') }}</button>
          </template>
        </template>

        <view class="v2-auth__phw">
          <input v-if="mode === 'register'" v-model="regForm.phone"
            placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-auth__input"
            type="number"
            :maxlength="15"
            :placeholder="t('mini.tpl.phone-11-digits')"
          />
        </view>
        <view class="v2-auth__phw">
          <input v-if="mode === 'register'" v-model="regForm.nickname"
            placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-auth__input"
            :maxlength="32"
            :placeholder="t('mini.tpl.nickname')"
          />
        </view>
        <view class="v2-auth__phw">
          <input v-if="mode === 'register'" v-model="regForm.credential"
            placeholder-class="feige-ph"
            cursor-spacing="20"
            class="v2-auth__input"
            :password="true"
            :placeholder="t('mini.auth.credentialNewPlaceholder')"
          />
        </view>
        <!-- 注册选校：公开校区列表单选（chip）+「就近校区」haversine 预选；
             列表为空或拉取失败才回退手填学校编号，注册不因列表故障硬阻塞 -->
        <template v-if="mode === 'register'">
          <text class="v2-auth__section">{{ t('mini.tpl.choose-campus') }}</text>
          <text v-if="campusesState === 'loading'" class="v2-auth__campus-hint">{{ t('mini.tpl.loading-campus-list') }}</text>
          <template v-else-if="campusesState === 'ready'">
            <view class="v2-auth__campus-list">
              <text
                v-for="campus in campuses"
                :key="campus.tenantId"
                class="v2-auth__campus-chip feige-press"
                :class="{ 'v2-auth__campus-chip--active': selectedSchoolId === campus.tenantId }"
                @tap="selectCampus(campus.tenantId)"
              >{{ campus.name }}</text>
            </view>
            <button
              class="v2-auth__ghost feige-press"
              :disabled="locating"
              @tap="handleNearestCampus"
            >{{ locating ? t('mini.tpl.locating') : t('mini.tpl.nearest-campus') }}</button>
          </template>
          <template v-else>
            <text class="v2-auth__campus-hint v2-auth__campus-unavailable">{{ t('mini.tpl.campus-list-unavailable-enter-the-campus-id-ask-') }}</text>
            <view class="v2-auth__phw">
              <input v-model="manualSchoolId" placeholder-class="feige-ph"
                cursor-spacing="20"
                class="v2-auth__input"
                type="number"
                :placeholder="t('mini.tpl.campus-id-ask-your-campus-admin')"
              />
            </view>
            <text class="v2-auth__campus-retry feige-press" @tap="reloadCampuses">{{ t('mini.tpl.retry-loading-campuses') }}</text>
          </template>
        </template>
        <!-- V-20 同意闭环：版本由 GET /agreements/consents-required 下发（客户端不得自造），
             勾选是「已阅读同意」的确认 UI，提交时按服务端下发的版本原样随 consents 上行。 -->
        <view v-if="mode === 'register' || wechatNeedPhone" class="v2-auth__consents">
          <text v-if="consentsState === 'loading'" class="v2-auth__campus-hint">{{ t('mini.tpl.loading-campus-list') }}</text>
          <text v-else-if="consentsState === 'unavailable'" class="v2-auth__campus-hint v2-auth__error">{{ t('mini.auth.consentUnavailable') }}</text>
          <template v-else>
            <view
              v-for="doc in consentsRequired"
              :key="doc.docKey"
              class="v2-auth__consent-row"
            >
              <view class="v2-auth__consent-check feige-press" @tap="toggleConsent(doc.docKey)">
                <text class="v2-auth__consent-box" :class="{ 'v2-auth__consent-box--on': agreedDocs[doc.docKey] }">{{ agreedDocs[doc.docKey] ? '✓' : '' }}</text>
                <text class="v2-auth__consent-label">{{ t('mini.auth.consentPrefix') }}</text>
              </view>
              <text class="v2-auth__consent-link feige-press" @tap="openAgreement(doc.url)">{{ doc.name }}</text>
            </view>
          </template>
        </view>
        <button
          v-if="mode === 'register'"
          class="v2-auth__primary feige-press"
          :disabled="registering || !canRegister"
          @tap="handleRegister"
        >{{ registering ? t('mini.tpl.signing-up') : t('mini.tpl.register') }}</button>
        <text v-if="errorText" class="v2-auth__error">{{ errorText }}</text>
        <text
          v-if="loginErrorCode === 'ACCOUNT_DISABLED'"
          class="v2-auth__campus-retry feige-press"
          @tap="goAppeal"
        >{{ t('mini.auth.appealEntry') }}</text>
        <text v-if="registerFeedback" :class="registerOk ? 'v2-auth__ok' : 'v2-auth__error'">{{ registerFeedback }}</text>
      </view>
    </view>

    <!-- 已登录（success）：身份 + 认证状态 -->
    <view v-else class="v2-auth__panel">
      <view class="feige-card v2-auth__card v2-auth__card--me">
        <view class="feige-avatar feige-avatar--lg v2-auth__me-avatar">
          <text>{{ (currentUser?.nickname || t('mini.tpl.avatar-fallback')).slice(0, 1) }}</text>
        </view>
        <view class="v2-auth__me-main">
          <text class="v2-auth__nickname">{{ currentUser?.nickname }}</text>
          <text class="v2-auth__meta">{{ t('mini.tpl.tenant') }} {{ currentUser?.tenantName ?? currentUser?.tenantId }}</text>
          <text class="v2-auth__meta">{{ t('mini.tpl.verification-status') }}{{ verificationLabel }}</text>
        </view>
      </view>

      <button class="feige-button feige-button--plain v2-auth__ghost feige-press" :disabled="verifying" @tap="handleLogout">{{ t('mini.tpl.sign-out') }}</button>

      <view v-if="intake !== true" class="feige-card v2-auth__card">
        <text>{{ intake === false ? t('mini.verification.intakeClosed') : t('mini.verification.intakeUnknown') }}</text>
        <button v-if="intake === null" class="feige-button feige-button--plain" @tap="loadSession">{{ t('mini.common.retry') }}</button>
        <text class="v2-auth__history-link" @tap="openVerificationHelp">{{ t('mini.verification.schoolHelp') }}</text>
        <text class="v2-auth__history-link" @tap="openVerificationHistory">{{ t('mini.verification.viewHistory') }}</text>
      </view>
      <!-- 认证提交入口：仅未认证/被拒/过期可见 -->
      <view v-if="showVerifyEntry" class="feige-card v2-auth__card v2-auth__card--verify">
        <text class="v2-auth__section">{{ t('mini.tpl.submit-student-verification') }}</text>
        <input v-model="verifyForm.studentNumber" placeholder-class="feige-ph" cursor-spacing="20" class="v2-auth__input" :placeholder="t('mini.tpl.student-id')" />
        <picker :range="verificationTypeLabels" :value="verificationTypeIndex" @change="onVerificationTypeChange">
          <view class="v2-auth__input v2-auth__input--picker">{{ t('mini.tpl.material-type') }}{{ verificationTypeLabels[verificationTypeIndex] }}</view>
        </picker>
        <button
          class="v2-auth__primary feige-press"
          :disabled="verifying || !canSubmitVerify"
          @tap="handleVerify"
        >{{ verifying ? t('mini.common.submitting') : t('mini.tpl.submit-verification') }}</button>
        <text v-if="verifyFeedback" :class="verifyOk ? 'v2-auth__ok' : 'v2-auth__error'">{{ verifyFeedback }}</text>
      </view>
      <view v-else-if="verification" class="feige-card v2-auth__card">
        <text class="v2-auth__meta">{{ verificationLabel }}（{{ verification.studentNumberMasked ?? '' }}）</text>
        <text class="v2-auth__history-link" @tap="openVerificationHistory">{{ t('mini.verification.viewHistory') }}</text>
      </view>

      <!--
        一次性材料上传槽：主路径 = 提交受理响应直接携带 uploadUrl；PENDING 期间槽位缺失或
        已过期（uploadExpiresAt 已过）时，可通过重签端点（POST /verifications/{id}/evidence-upload-url）
        重新获取，不再"离开本页就永远失去上传入口"。服务端签发的是 S3 预签名 PUT（仅 host 参与
        签名），客户端把图片字节直传过去即可；重签 503（对象存储未装配）走 errorTextOf 如实提示。
      -->
      <view v-if="showMaterialCard" class="feige-card v2-auth__card v2-auth__card--verify">
        <text class="v2-auth__section">{{ verification?.evidenceProgress === 'READY' ? t('mini.verification.notePending') : slotUsable ? uploadWindowLabel : slotMissingLabel }}</text>
        <button
          v-if="slotUsable && verification?.evidenceProgress !== 'READY'"
          class="v2-auth__ghost feige-press"
          :disabled="materialState === 'uploading'"
          @tap="chooseAndUploadMaterial"
        >{{ materialButtonLabel }}</button>
        <button
          v-else
          class="v2-auth__ghost feige-press"
          :disabled="reissuing"
          @tap="handleReissueUploadUrl"
        >{{ reissuing ? t('mini.tpl.fetching') : verification?.evidenceProgress === 'READY' ? t('mini.verification.replaceMaterial') : t('mini.tpl.refetch-upload-link') }}</button>
        <text v-if="reissueError" class="v2-auth__error">{{ reissueError }}</text>
        <text v-if="materialState === 'failed'" class="v2-auth__error">{{ materialError }}</text>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
  <PrivacyAuthorizationSheet />
</template>

<script lang="ts">
/**
 * S1 抑制标志已收编进 services/auth/silent-login（markLoggedOut/clearLoginSuppression）：
 * auth/settings/security 三处登出路径统一走唯一出口，auth 页不再持有模块级标志。
 */
</script>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import PrivacyAuthorizationSheet from '../shared/PrivacyAuthorizationSheet.vue'

/**
 * V2 平行实现：登录 + 注册选校 + 学生认证状态/提交入口。
 * 只依赖 v2 身份接口、公开校区列表（campus 服务）与 v2 client（不 import V1 页面/服务）。
 * 租户上下文由服务端从 access token 得出，本页绝不提交 schoolId。
 * 认证材料：提交受理响应可能带一次性上传槽（S3 预签名 PUT，仅 host 参与签名），
 * 页面负责选图并把字节直传过去；槽位缺失/过期时通过重签端点重新获取（PENDING 期间），
 * 失效（403/410）与 503（对象存储未装配）都如实告知，不伪装成功。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { forumDraftScope, forumWriteOptions } from '../../stores/forum-draft-owner'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
// 登录优化批次：无感登录唯一实现（auth 页 onMounted 是三个触发点之一）。
import { attemptSilentWechatLogin, clearLoginSuppression, markLoggedOut } from '../../services/auth/silent-login'
import { wechatSession, getCaptcha, type AuthCaptchaIssue } from '../../services/api/identity'
import { listPublicCampuses, type CampusPublicItem } from '../../services/api/campus'
// 邀请自动绑定（V137）：登录/注册成功后兑换深链带来的邀请码（先到先得）。
import { redeemInviteCode } from '../../services/api/growth'
import { V2ApiError, apiClient, createTaroTokenStore, type AuthTokens } from '../../services/api/client'
// R-15 第三刀：登录成功/登出后同步 session store（token 仍只写既有 storage 封装）。
import { useSessionStore } from '../../stores/session'
import {
  IDENTITY_PATHS,
  login,
  logout,
  me,
  myVerification,
  myEffectiveActions,
  confirmVerificationEvidence,
  passwordResetChallenge,
  passwordResetConfirm,
  listConsentsRequired,
  register,
  reissueVerificationEvidenceUploadUrl,
  submitVerification,
  uploadVerificationEvidenceBytes,
  type PasswordResetChallenge,
} from '../../services/api/identity'
import type { CurrentUser, StudentVerification, ConsentRequiredDocument } from '../../services/api/identity'
import { guessMimeType, putBytesToUploadUrl, readFileBytes } from '../../services/api/media'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind, type PagePhase } from '../shared/page-utils'
import { applyRestrictionFromServer, restrictionFromProfile } from '../shared/account-restriction'
import FeigeErrorPhase from '../shared/FeigeErrorPhase.vue'
import FeigeLoading from '../shared/FeigeLoading.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
// H5：材料直传对象存储会被页面 CSP（connect-src 'self'）拦下，改走服务端同源代理写入
const feigeH5Runtime = process.env.TARO_ENV === 'h5'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const tokenStore = createTaroTokenStore()
const sessionStore = useSessionStore()
const state = ref<PagePhase>('loading')
const errorText = ref('')
/** 上次失败的错误码：仅用于 ACCOUNT_DISABLED 时亮出公开申诉入口，不做别的分支。 */
const loginErrorCode = ref('')

function noteLoginError(cause: unknown): void {
  loginErrorCode.value = cause instanceof V2ApiError ? cause.code : ''
}

// ── 邀请自动绑定（V137，先到先得）──────────────────────────────────────────────
// 深链（H5 海报二维码 → /#/v2/pages/auth/index?invite=CODE）与 weapp 分享卡片
// （path = /v2/pages/auth/index?invite=CODE）两条链路都在本页落地。
// 时序：onMounted 读路由参数 invite → 落 storage（v2_pending_invite_code）→
// 登录/注册成功后取出兑换 → 用后即删（无论成败）。
// 注册成功本身不发令牌（register 只建档），兑换顺延到随后的登录成功——键一直在，
// 不会丢；兑换失败（含 409 已被邀请过/码无效）一律静默清除，绝不阻断登录流。
const PENDING_INVITE_KEY = 'v2_pending_invite_code'

/** 路由参数里的邀请码：8 位宽松校验（大小写/ILO 混淆交给服务端归一），空/畸形不落库。 */
function pendingInviteCodeFromRoute(): string {
  const params = Taro.getCurrentInstance?.().router?.params as Record<string, string | undefined> | undefined
  const raw = typeof params?.invite === 'string' ? params.invite.trim() : ''
  return /^[0-9A-Za-z]{8}$/.test(raw) ? raw.toUpperCase() : ''
}

function stashPendingInviteCode(): void {
  const inviteCode = pendingInviteCodeFromRoute()
  if (!inviteCode) return
  try {
    Taro.setStorageSync(PENDING_INVITE_KEY, inviteCode)
  } catch {
    // 存储不可用：自动绑定失效但不影响登录，不伪装成"已绑定"
  }
}

/** 取出并立即删除（用后即删）：不管后续兑换成败，键都不复用、不残留给下一个账号。 */
function takePendingInviteCode(): string {
  let inviteCode = ''
  try {
    const raw = Taro.getStorageSync(PENDING_INVITE_KEY)
    if (typeof raw === 'string') inviteCode = raw.trim()
    Taro.removeStorageSync(PENDING_INVITE_KEY)
  } catch {
    return ''
  }
  return inviteCode
}

/** 兑换暂存邀请码：成功 toast 恭喜（奖励分文案复用 invite.redeemRewards）；409/其余错误全静默。 */
async function redeemPendingInvite(): Promise<void> {
  const inviteCode = takePendingInviteCode()
  if (!inviteCode) return
  try {
    const result = await redeemInviteCode(inviteCode, { skipRetry: true })
    feigeToast(t('mini.invite.redeemRewards', { points: result.inviteeRewardPoints }))
  } catch {
    // 已被邀请过（uk_invite_invitee 先到先得）/码无效/网络失败：静默清除，登录流照常继续
  }
}

/** 账号封禁无法登录：带上刚才输入的标识跳到公开申诉页（页面不需要令牌）。 */
function goAppeal(): void {
  const identifierText = identifier.value.trim()
  const query = identifierText ? `?identifier=${encodeURIComponent(identifierText)}` : ''
  void Taro.navigateTo({ url: `/v2/pages/appeal/index${query}` })
}
const errorKind = ref<PageErrorKind>('error')
const currentUser = ref<CurrentUser | null>(null)
const verification = ref<StudentVerification | null>(null)

const identifier = ref('')
const credential = ref('')
// 图形验证码（V71，登录必填、一次性）：拉图失败不阻塞页面，提交时服务端如实拒绝。
const captcha = ref<AuthCaptchaIssue | null>(null)
const captchaCode = ref('')

async function loadCaptcha(): Promise<void> {
  captchaCode.value = ''
  try {
    captcha.value = await getCaptcha()
  } catch {
    captcha.value = null
  }
}

// 注册模式：契约 AuthRegisterRequest = phone/nickname/credential/homeSchoolId（注册只建档不发令牌）。
// 选校走公开校区列表（listPublicCampuses，匿名可访问）单选 + 「就近校区」haversine 预选；
// 列表为空或拉取失败才回退手填学校编号（列表不可用态），注册永不因列表故障硬阻塞。
const mode = ref<'login' | 'register' | 'recover'>('login')

// 账号 + 口令 + 图形验证码只属于 H5。weapp 的登录入口是微信静默登录 + 手机号授权，
// 表单在本端不渲染——撤的是入口，不是后端能力（/auth/login 仍为 H5 服务）。
const credentialFormVisible = computed(() => mode.value === 'login' && !feigeWeappRuntime)

// ── 忘记密码（V72）：手机号+全名+验证码 → 密保作答 → 重置 ──
const recoverForm = ref({ phone: '', fullName: '' })
const recoverCaptcha = ref<AuthCaptchaIssue | null>(null)
const recoverCaptchaCode = ref('')
const recoverChallenge = ref<PasswordResetChallenge | null>(null)
const recoverAnswers = ref<Record<string, string>>({})
const recoverNewPassword = ref('')
const recoverBusy = ref(false)

/** 切换模式：进 recover 拉一张独立验证码（登录/找回各用各的，互不烧码）；
 *  进 register 才懒拉公开校区列表（成功后本页会话内复用，失败下次进入自动重试）。 */
function switchMode(next: 'login' | 'register' | 'recover'): void {
  mode.value = next
  recoverChallenge.value = null
  recoverAnswers.value = {}
  recoverNewPassword.value = ''
  void loadCaptcha()
  if (next === 'recover') void loadRecoverCaptcha()
  if (next === 'register') { void loadCampuses(); void loadConsentsRequired() }
}

async function loadRecoverCaptcha(): Promise<void> {
  recoverCaptchaCode.value = ''
  try {
    recoverCaptcha.value = await getCaptcha()
  } catch {
    recoverCaptcha.value = null
  }
}

async function handleRecoverChallenge(): Promise<void> {
  if (recoverBusy.value) return
  const phone = recoverForm.value.phone.trim()
  const fullName = recoverForm.value.fullName.trim()
  if (!phone || !fullName) {
    errorText.value = t('mini.tpl.phone-and-full-name-are-required')
    state.value = 'empty'
    return
  }
  if (!recoverCaptcha.value || !recoverCaptchaCode.value.trim()) {
    errorText.value = t('mini.tpl.please-enter-the-captcha')
    state.value = 'empty'
    return
  }
  recoverBusy.value = true
  try {
    recoverChallenge.value = await passwordResetChallenge({
      identifier: phone,
      fullName,
      captchaId: recoverCaptcha.value.captchaId,
      captchaCode: recoverCaptchaCode.value.trim(),
    }, { skipRetry: true })
    recoverAnswers.value = {}
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.tpl.identity-verification-failed-check-your-phone-nu'))
    state.value = 'empty'
    // 挑战验证码一次性：失败后重拉。
    await loadRecoverCaptcha()
  } finally {
    recoverBusy.value = false
  }
}

async function handleRecoverReset(): Promise<void> {
  const challenge = recoverChallenge.value
  if (!challenge || recoverBusy.value) return
  const answers = challenge.questions.map(question => ({
    questionKey: question.key,
    answer: (recoverAnswers.value[question.key] ?? '').trim(),
  }))
  if (answers.some(answer => answer.answer === '')) {
    errorText.value = t('mini.tpl.please-answer-all-security-questions')
    state.value = 'empty'
    return
  }
  if (recoverNewPassword.value.length < 8) {
    errorText.value = t('mini.tpl.new-password-must-be-at-least-8-characters')
    state.value = 'empty'
    return
  }
  recoverBusy.value = true
  try {
    await passwordResetConfirm({
      challengeId: challenge.challengeId,
      answers,
      newPassword: recoverNewPassword.value,
    }, { skipRetry: true })
    recoverNewPassword.value = ''
    recoverChallenge.value = null
    identifier.value = recoverForm.value.phone.trim()
    feigeToast(t('mini.tpl.password-reset-sign-in-with-the-new-password'))
    mode.value = 'login'
    void loadCaptcha()
  } catch (cause) {
    errorText.value = errorTextOf(cause, t('mini.tpl.security-answers-are-incorrect-or-the-challenge-'))
    // 答案错误计入预算，且验证码已随挑战流程走完——重置失败留在当前步让用户重试作答。
  } finally {
    recoverBusy.value = false
  }
}
// ── 注册选校：公开校区列表（GET /api/v2/campuses，匿名）+「就近校区」建议 ──
// lazy：首次切到注册态才拉取；响应条目 tenantId 是契约 TenantId（十进制字符串），latitude/longitude 可能未配置（null）。
const campuses = ref<CampusPublicItem[]>([])
type CampusesPhase = 'loading' | 'ready' | 'unavailable'
const campusesState = ref<CampusesPhase>('loading')
const selectedSchoolId = ref<string | null>(null)
const manualSchoolId = ref('')
const locating = ref(false)
let campusesLoaded = false

/** 拉公开校区列表：成功且非空 → ready（chip 单选）；空/失败 → unavailable（回退手填编号）。 */
async function loadCampuses(force = false): Promise<void> {
  if (campusesLoaded && !force) return
  campusesState.value = 'loading'
  try {
    const list = await listPublicCampuses()
    campuses.value = Array.isArray(list?.items) ? list.items : []
    campusesLoaded = true
    campusesState.value = campuses.value.length > 0 ? 'ready' : 'unavailable'
    // 列表就绪后做一次启动预选：仅当用户此前已授予定位权限时静默就近；未授权不弹窗（保持手动）。
    void autoNearestIfAuthorized()
  } catch {
    // 列表不可用不阻塞注册：回退手填学校编号；不置 campusesLoaded，下次进入注册态自动重试
    campuses.value = []
    campusesState.value = 'unavailable'
  }
}

function selectCampus(tenantId: string): void {
  selectedSchoolId.value = tenantId
}

function reloadCampuses(): void {
  void loadCampuses(true)
}

/** 球面距离（haversine，公里）：「就近校区」排序依据。 */
function haversineKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const toRad = Math.PI / 180
  const dLat = (lat2 - lat1) * toRad
  const dLng = (lng2 - lng1) * toRad
  const half = Math.sin(dLat / 2) ** 2 + Math.cos(lat1 * toRad) * Math.cos(lat2 * toRad) * Math.sin(dLng / 2) ** 2
  return 2 * 6371 * Math.asin(Math.sqrt(half))
}

/** 坐标齐全判定（类型谓词：过滤后 latitude/longitude 收窄为 number，供 haversine 直接取用）。 */
function hasCampusCoords(campus: CampusPublicItem): campus is CampusPublicItem & { latitude: number; longitude: number } {
  return typeof campus.latitude === 'number' && Number.isFinite(campus.latitude)
    && typeof campus.longitude === 'number' && Number.isFinite(campus.longitude)
}

/**
 * 「就近校区」：wgs84 定位一次，按 haversine 升序重排（无坐标校区按原序垫底）并预选最近者。
 * 定位被拒/失败 → toast 引导手动选择（不动列表与已选）；所有校区都没配坐标 → toast 如实说明。
 */
async function handleNearestCampus(): Promise<void> {
  await applyNearestCampus(false)
}

/**
 * 就近预选的实现：手动按钮（silent=false）失败要 toast 说明；启动自动预选（silent=true）
 * 全程静默——它只是"顺手帮用户选好默认值"，任何失败都不打扰（未授权/失败都保持手动选择态）。
 */
async function applyNearestCampus(silent: boolean): Promise<void> {
  if (locating.value || campusesState.value !== 'ready') return
  locating.value = true
  try {
    const location = await Taro.getLocation({ type: 'wgs84' })
    const ranked = campuses.value
      .filter(hasCampusCoords)
      .map((campus) => ({
        campus,
        distanceKm: haversineKm(location.latitude, location.longitude, campus.latitude, campus.longitude),
      }))
      .sort((a, b) => a.distanceKm - b.distanceKm)
    if (ranked.length === 0) {
      if (!silent) {
        feigeToast(t('mini.tpl.campus-coordinates-are-not-configured-choose-man'))
      }
      return
    }
    campuses.value = [
      ...ranked.map((entry) => entry.campus),
      ...campuses.value.filter((campus) => !hasCampusCoords(campus)),
    ]
    selectedSchoolId.value = ranked[0].campus.tenantId
  } catch {
    if (!silent) {
      feigeToast(t('mini.tpl.location-not-authorized-choose-a-campus-manually'))
    }
  } finally {
    locating.value = false
  }
}

/**
 * 启动自动预选（仅注册态选校那一次）：先查授权状态，只有用户<a>此前已授权</a>定位才静默
 * 就近预选——绝不自动弹授权窗（微信要求位置权限由用户主动触发；未授权/拒绝过的用户
 * 继续用「就近校区」按钮主动触发，弹窗说明由那次交互承载）。
 */
async function autoNearestIfAuthorized(): Promise<void> {
  if (mode.value !== 'register') return
  try {
    const setting = await Taro.getSetting()
    if (setting.authSetting?.['scope.userLocation'] !== true) return
    await applyNearestCampus(true)
  } catch {
    // 授权状态读不到：静默放弃，手动路径不受影响
  }
}

const regForm = ref({ phone: '', nickname: '', credential: '' })
const registering = ref(false)
const registerFeedback = ref('')
const registerOk = ref(false)

// 校区取值：列表可用必须选中一项；列表不可用（含加载中未就绪）走手填编号（1-19 位数字，与旧口径一致）
const schoolIdReady = computed(() =>
  campusesState.value === 'ready'
    ? selectedSchoolId.value !== null
    : /^[0-9]{1,19}$/.test(manualSchoolId.value.trim()))

const canRegister = computed(() =>
  /^\+?[0-9]{11,15}$/.test(regForm.value.phone.trim())
  && regForm.value.nickname.trim().length > 0
  && regForm.value.credential.length >= 8
  && schoolIdReady.value)

// ── V-20 同意闭环：进注册态懒拉 consents-required（与校区列表同批）；勾选本地确认，
//    提交按服务端下发版本原样组装 consents——未全部勾选本地拦截（合规不静默）。
const consentsRequired = ref<ConsentRequiredDocument[]>([])
const consentsState = ref<'idle' | 'loading' | 'ready' | 'unavailable'>('idle')
const agreedDocs = ref<Record<string, boolean>>({})

async function loadConsentsRequired(): Promise<void> {
  consentsState.value = 'loading'
  try {
    consentsRequired.value = await listConsentsRequired()
    consentsState.value = 'ready'
  } catch {
    consentsState.value = 'unavailable'
  }
}

function toggleConsent(docKey: string): void {
  agreedDocs.value = { ...agreedDocs.value, [docKey]: !agreedDocs.value[docKey] }
}

function openAgreement(url: string): void {
  void Taro.navigateTo({ url }).catch(() => undefined)
}

function consentsAllAgreed(): boolean {
  return consentsRequired.value.length > 0
    && consentsRequired.value.every((doc) => agreedDocs.value[doc.docKey] === true)
}

async function handleRegister(): Promise<void> {
  if (!canRegister.value || registering.value) return
  if (!consentsAllAgreed()) {
    registerOk.value = false
    registerFeedback.value = t('mini.auth.consentUnchecked')
    return
  }
  // 契约事实：AuthRegisterRequest.homeSchoolId 是 TenantId（string）。手填路径按原始十进制
  // 字符串直传——过 Number() 会让 >2^53 的 ID 在 JS 侧静默失真（服务端注释同口径）；
  // 列表路径的 tenantId 与手填路径同为 TenantId 线格式，两条路都原样直传，不做数字往返。
  const chosenSchoolId = campusesState.value === 'ready'
    ? selectedSchoolId.value
    : manualSchoolId.value.trim()
  if (chosenSchoolId === null || !/^[0-9]+$/.test(chosenSchoolId)) {
    registerOk.value = false
    registerFeedback.value = t('mini.tpl.choose-a-campus-first')
    return
  }
  registering.value = true
  registerFeedback.value = ''
  errorText.value = ''
  try {
    await register({
      phone: regForm.value.phone.trim(),
      nickname: regForm.value.nickname.trim(),
      credential: regForm.value.credential,
      homeSchoolId: chosenSchoolId,
      // V-20：按服务端下发的版本原样提交（客户端不得自造版本）
      consents: consentsRequired.value.map((doc) => ({ docKey: doc.docKey, version: doc.version })),
    }, { skipRetry: true })
    registerOk.value = true
    registerFeedback.value = t('mini.tpl.signed-up-please-sign-in')
    identifier.value = regForm.value.phone.trim()
    credential.value = ''
    regForm.value = { phone: '', nickname: '', credential: '' }
    selectedSchoolId.value = null
    manualSchoolId.value = ''
    mode.value = 'login'
  } catch (cause) {
    registerOk.value = false
    registerFeedback.value = errorTextOf(cause, t('mini.tpl.sign-up-failed-try-again-later'))
  } finally {
    registering.value = false
  }
}

const verifying = ref(false)
const intake = ref<boolean | null>(null)
const verifyFeedback = ref('')
const verifyOk = ref(false)
const verifyForm = ref({ studentNumber: '' })

/** 材料直传四态：待上传 / 上传中 / 已上传 / 失败（失败可重选重传，槽位失效除外）。 */
type MaterialPhase = 'idle' | 'uploading' | 'done' | 'failed'
const materialState = ref<MaterialPhase>('idle')
const materialError = ref('')
let verificationOwner: string | null = null
function acceptsLoadedVerification() {
  if (verificationOwner !== null && verificationOwner === forumDraftScope().session) return true
  verifyForm.value.studentNumber = ''
  verifyFeedback.value = ''
  reissueError.value = materialError.value = ''
  currentUser.value = null
  void loadSession()
  return false
}
let verificationEpoch = 0
function operation() {
  const epoch = verificationEpoch
  const session = forumDraftScope().session
  return () => epoch === verificationEpoch && session === forumDraftScope().session
}
onBeforeUnmount(() => { verificationEpoch++ })

/** 重签拿到的新上传槽：优先于 verification 里可能残留的旧槽（重签的一定更新）。 */
const reissuedSlot = ref<{ uploadUrl: string; uploadExpiresAt?: string } | null>(null)
const reissuing = ref(false)
const reissueError = ref('')

/** 当前生效槽位：重签结果优先，否则回落到提交响应里下发的一次性槽。 */
const activeSlot = computed<{ uploadUrl: string; uploadExpiresAt?: string } | null>(() => {
  if (reissuedSlot.value?.uploadUrl) return reissuedSlot.value
  const current = verification.value
  return current?.uploadUrl ? { uploadUrl: current.uploadUrl, uploadExpiresAt: current.uploadExpiresAt } : null
})

/** 槽位过期判定只依据服务端下发的 uploadExpiresAt，客户端不发明时效。 */
const slotExpired = computed(() => {
  const expiresAt = activeSlot.value?.uploadExpiresAt
  if (!expiresAt) return false
  const parsed = Date.parse(expiresAt)
  return Number.isFinite(parsed) && parsed < Date.now()
})

/** 服务端只在"新建且需要材料"的受理响应里下发 uploadUrl；离开本页再回来就没有了。 */
const pendingUploadUrl = computed(() => activeSlot.value?.uploadUrl ?? '')

const verificationStatus = computed(() => verification.value?.status ?? currentUser.value?.verification ?? '')
const isPendingVerification = computed(() => verificationStatus.value === 'PENDING')

/** PENDING 期间材料卡片常驻：有可用槽位 → 直传；没有/过期 → 重签入口。 */
const showMaterialCard = computed(() => isPendingVerification.value)
const slotUsable = computed(() => activeSlot.value !== null && !slotExpired.value)
const slotMissingLabel = computed(() => (slotExpired.value ? t('mini.tpl.upload-link-expired-you-can-fetch-it-again') : t('mini.tpl.no-material-upload-link-yet-fetch-it-again')))

const uploadWindowLabel = computed(() => {
  const expiresAt = activeSlot.value?.uploadExpiresAt
  return expiresAt ? t('mini.tpl.select-and-upload-documents-valid-until-p1', { p1: (formatDateTime(expiresAt)) }) : t('mini.tpl.select-and-upload-proof-materials')
})

const materialButtonLabel = computed(() => {
  if (materialState.value === 'uploading') return t('mini.tpl.uploading')
  return materialState.value === 'failed' ? t('mini.tpl.select-and-upload-again') : t('mini.tpl.select-an-image-and-upload')
})

/**
 * 直传失败时的诚实文案：上传槽是短时效一次性资源，403/410 意味着链接已失效或被拒；
 * PENDING 期间可通过"重新获取上传链接"重签新槽位，不必等审核出结果。
 */
function materialUploadErrorText(cause: unknown): string {
  const raw = cause instanceof Error ? cause.message : String(cause)
  if (/HTTP\s*(403|404|410)/.test(raw)) {
    return t('mini.tpl.p1-upload-link-expired-fetch-a-new-link-and-retr', { p1: (raw) })
  }
  return raw || t('mini.tpl.failed-to-upload-materials-retry')
}

/**
 * 重签上传槽（POST /verifications/{id}/evidence-upload-url）：本人 PENDING 认证可重复调用；
 * 503（对象存储未装配 CAPABILITY_NOT_CONFIGURED）等失败走 errorTextOf 如实提示，不伪装成功。
 */
async function handleReissueUploadUrl(): Promise<void> {
  if (!acceptsLoadedVerification()) return
  const target = verification.value
  const verificationId = target?.id
  if (!target || !verificationId || !target.version || reissuing.value) return
  const current = operation()
  reissuing.value = true
  reissueError.value = ''
  try {
    const slot = await reissueVerificationEvidenceUploadUrl(verificationId, {
      expectedVersion: target.version,
      ...(target.evidenceVersion && target.evidenceProgress !== 'READY' ? { evidenceVersion: target.evidenceVersion } : {}),
    }, { skipRetry: true, ...forumWriteOptions(current) })
    if (!current() || verification.value?.id !== verificationId) return
    reissuedSlot.value = slot
    verification.value = { ...target, version: slot.version, evidenceVersion: slot.evidenceVersion, evidenceProgress: slot.evidenceProgress }
    // 新槽位到手：重置上传四态，复用既有"选图直传"卡片流程
    materialState.value = 'idle'
    materialError.value = ''
  } catch (cause) {
    if (!current()) return
    reissueError.value = errorTextOf(cause, t('mini.tpl.failed-to-get-the-upload-link-try-again-later'))
  } finally {
    if (current()) reissuing.value = false
  }
}

/**
 * 选图并把字节直传到服务端签发的一次性上传槽。
 * 服务端事实（S3VerificationEvidenceAdapter.stage → S3BlobStorageAdapter.signPut）：
 * 预签名 PUT，仅 host 参与签名（UNSIGNED-PAYLOAD），Content-Type 头不必签名，裸 PUT 字节即可。
 */
async function chooseAndUploadMaterial(): Promise<void> {
  // H5 走同源代理（POST /verifications/{id}/evidence-bytes），只需要认证单 ID；
  // weapp 才需要预签名 PUT 槽位。此前 H5 也被 pendingUploadUrl 前置闸拦住——
  // 服务端只在提交/重签响应里下发 uploadUrl，GET /verifications/me 永不回传，
  // 用户离开页面再回来就被锁死在"重新获取上传链接"上，看不到选图/拍照入口。
  if (feigeH5Runtime) {
    if (!verification.value?.id || materialState.value === 'uploading') return
  } else if (!pendingUploadUrl.value || materialState.value === 'uploading') {
    return
  }
  materialError.value = ''

  // weapp 预签名 PUT 槽位（H5 分支不用它，走同源代理）
  const uploadUrl = pendingUploadUrl.value
  const target = verification.value
  if (!target?.id || !target.version || !target.evidenceVersion || target.evidenceProgress === 'READY') return
  if (!acceptsLoadedVerification()) return
  const current = operation()
  const guard = forumWriteOptions(() => current() && verification.value?.id === target.id && verification.value?.version === target.version)

  let filePath: string
  let originalFile: Blob | undefined
  try {
    const chosen = await Taro.chooseMedia({ count: 1, mediaType: ['image'] })
    filePath = chosen.tempFiles?.[0]?.tempFilePath ?? ''
    // H5 的 chooseMedia 带回 originalFileObj（File/Blob）：优先走 file.arrayBuffer()
    // 最可靠路径，不依赖 blob: URL fetch 兜底（H5 无 getFileSystemManager）。
    originalFile = chosen.tempFiles?.[0]?.originalFileObj as Blob | undefined
  } catch {
    return // 用户取消选图：不是失败，保持当前状态
  }
  if (!filePath || !current()) return

  materialState.value = 'uploading'
  try {
    const bytes = await readFileBytes(filePath, originalFile)
    guard.assertCurrent()
    const mimeType = guessMimeType(filePath)
    if (feigeH5Runtime) {
      // H5：直传对象存储预签名地址被页面 CSP 拦，改由服务端同源代写同一 evidenceRef
      const verificationId = verification.value?.id
      if (!verificationId) throw new Error(t('mini.tpl.verification-record-missing-refresh-the-page-and'))
      await uploadVerificationEvidenceBytes(verificationId, target.evidenceVersion, bytes, guard)
    } else {
      await putBytesToUploadUrl(uploadUrl, bytes, mimeType)
    }
    guard.assertCurrent()
    const confirmed = await confirmVerificationEvidence(target.id, target.evidenceVersion, target.version, guard)
    guard.assertCurrent()
    if (confirmed.evidenceProgress !== 'READY' || confirmed.currentEvidenceVersion !== target.evidenceVersion) throw new Error(t('mini.verification.materialMissing'))
    verification.value = confirmed
    reissuedSlot.value = null
    materialState.value = 'done'
    verifyOk.value = true
    verifyFeedback.value = t('mini.tpl.materials-uploaded-awaiting-campus-review')
  } catch (cause) {
    if (!current()) return
    materialState.value = 'failed'
    materialError.value = materialUploadErrorText(cause)
  }
}

/** 材料类型四种可自助提交（契约同名枚举，V69 扩到校园卡/学信网截图）：全部走"上传材料+人工审核"。
 * 学校代码不再由页面提交——提交到哪所学校由令牌决定。 */
const VERIFICATION_TYPES = ['STUDENT_CARD', 'CAMPUS_CARD', 'ENROLLMENT_PROOF', 'ACADEMIC_NETWORK'] as const
const verificationTypeLabels = [t('mini.tpl.student-id-photo'), t('mini.tpl.campus-card-photo'), t('mini.tpl.admission-letter-enrollment-proof'), t('mini.tpl.chsi-screenshot')]
const verificationTypeIndex = ref(0)

function onVerificationTypeChange(event: { detail?: { value?: number | string } }): void {
  const raw = Number(event?.detail?.value ?? 0)
  verificationTypeIndex.value = Number.isNaN(raw) ? 0 : Math.min(Math.max(raw, 0), VERIFICATION_TYPES.length - 1)
}

// M16：canLogin 不再要求 captcha 已加载——拉图失败时按钮可点，提交由服务端校验 captchaId/码
// 并在 catch 里重拉一张，避免拉图失败把登录按钮永久置灰。
const canLogin = computed(() => identifier.value.trim().length > 0 && credential.value.length > 0
  && captchaCode.value.trim().length > 0)
/** 模板分支内的 state 已被 vue-tsc 收窄，提交中判定统一走该计算属性避免无交叠比较。 */
const isSubmitting = computed(() => state.value === 'submitting')
const canSubmitVerify = computed(() => verifyForm.value.studentNumber.trim().length >= 4)

const verificationLabel = computed(() => {
  const status = verification.value?.status ?? currentUser.value?.verification
  const labels: Record<string, string> = {
    get UNVERIFIED() { return t('mini.enums.data.unverified') },
    get PENDING() { return verification.value?.evidenceProgress === 'READY' ? t('mini.enums.data.under-review') : t('mini.verification.materialMissing') },
    get VERIFIED() { return t('mini.enums.data.verified') },
    get REJECTED() { return t('mini.enums.data.rejected') },
    get EXPIRED() { return t('mini.enums.data.expired') },
    get REVOKED() { return t('mini.enums.data.revoked') },
  }
  return status ? (labels[status] ?? status) : t('mini.tpl.unknown')
})

/** 服务端认证状态未达标时才展示提交入口（按钮可用性来自服务端字段，不来自本地猜测）。 */
const showVerifyEntry = computed(() => {
  const status = verification.value?.status ?? currentUser.value?.verification ?? 'UNVERIFIED'
  return intake.value === true && status !== 'VERIFIED' && status !== 'PENDING'
})

async function loadSession(): Promise<void> {
  verificationEpoch++
  if (verificationOwner !== forumDraftScope().session) verifyForm.value.studentNumber = ''
  verificationOwner = null
  intake.value = null
  const current = operation()
  verification.value = null
  reissuedSlot.value = null
  materialState.value = 'idle'
  reissuing.value = false
  verifying.value = false
  state.value = 'loading'
  errorText.value = ''
  try {
    // R-15 收尾：登录成功/带令牌进页都会走这里的 me()——直接用它回填 session.viewer，
    // 不额外发第二个 profile 请求；失败只影响页面态，不影响登录流程（tokens 已落库）。
    const profile = await me({ skipCache: true, ...forumWriteOptions(current) })
    if (!current()) return
    currentUser.value = profile
    // 受限态只认服务端下发：mutedUntil 在未来才提示禁言；封禁账号在 /me 前置已拒绝。
    applyRestrictionFromServer(restrictionFromProfile(profile))
    sessionStore.markViewer({
      id: profile.userId,
      tenantId: profile.tenantId,
      nickname: profile.nickname,
    })
    try {
      const [record, policy] = await Promise.all([
        myVerification({ skipCache: true, ...forumWriteOptions(current) }),
        myEffectiveActions({ skipCache: true, ...forumWriteOptions(current) }).then(value => value.studentVerificationEnabled, () => null),
      ])
      if (!current()) return
      verificationOwner = forumDraftScope().session
      intake.value = policy
      verification.value = record
    } catch (cause) {
      if (!current()) return
      throw cause
    }
    // PENDING 且内存里没有一次性上传槽：自动重签一个，让"选图上传"按钮直接可用。
    // 之前要用户手动点"重新获取上传链接"——uploadUrl 是页面内存态，离开页面就没了，
    // 回来后不自动重签会让用户面对一个没有选图入口的死卡片（2026-11-01 用户实测）。
    // 503（对象存储未装配）等失败静默：卡片回落到"重新获取"按钮 + 如实错误，不伪装成功。
    if (verification.value?.status === 'PENDING' && verification.value.evidenceProgress !== 'READY' && verification.value.id && !activeSlot.value?.uploadUrl) {
      void handleReissueUploadUrl()
    }
    state.value = 'success'
  } catch (cause) {
    if (!current()) return
    const info = describePageError(cause)
    if (info.kind === 'auth') {
      // 本地挂着已失效的令牌：清掉直接回登录表单，而不是停在报错页
      tokenStore.clear()
    sessionStore.reset()
      state.value = 'empty'
      return
    }
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

/** M17：登录成功后回到来源页。被 401 踢到 auth 的用户，栈里还有原页 → navigateBack；
 *  栈空（reLaunch 进来的）→ switchTab 回首页 feed，不再停在"已登录"卡片页。 */
function redirectAfterLogin(): void {
  if (Taro.getCurrentPages().length > 1) {
    void Taro.navigateBack().catch(() => {
      void Taro.switchTab({ url: '/v2/pages/feed/index' }).catch(() => undefined)
    })
  } else {
    void Taro.switchTab({ url: '/v2/pages/feed/index' }).catch(() => undefined)
  }
}

async function handleLogin(): Promise<void> {
  if (!canLogin.value || state.value === 'submitting') return
  state.value = 'submitting'
  errorText.value = ''
  loginErrorCode.value = ''
  try {
    const tokens: AuthTokens = await login({
      identifier: identifier.value.trim(),
      credential: credential.value,
      captchaId: captcha.value?.captchaId ?? '',
      captchaCode: captchaCode.value.trim(),
    }, { skipRetry: true })
    tokenStore.saveTokens(tokens)
    sessionStore.syncFromStorage()
    // 用户主动登录成功：解除登出抑制（silent-login 服务成功路径也会自清，双保险）
    clearLoginSuppression()
    await loadSession()
    // 邀请自动绑定（V137）：登录成功即兑换深链带来的邀请码（409 静默，不阻断跳转）
    await redeemPendingInvite()
    redirectAfterLogin()
  } catch (cause) {
    noteLoginError(cause)
    errorText.value = errorTextOf(cause, t('mini.tpl.sign-in-failed-check-your-account-and-password'))
    state.value = 'empty'
    // 验证码一次性：本次尝试已作废，重拉一张再试。
    await loadCaptcha()
  }
}

// ---------- 微信无感登陆（V56，weapp 专用；H5 无 wx 对象不走此分支） ----------

const wechatNeedPhone = ref(false)
const wechatBusy = ref(false)

/** 静默尝试：委托 silent-login 服务（单飞/抑制统一收口），按 outcome 映射页面 UI。
 *  logged-in → 落库后 loadSession 回填 viewer；need-phone → 亮手机号授权按钮；
 *  failed → 按 errorText 如实呈现（weapp 无账密兜底）；其余 outcome 停在当前态。 */
async function silentWechatLogin(): Promise<void> {
  const result = await attemptSilentWechatLogin()
  if (result.outcome === 'need-phone') {
    wechatNeedPhone.value = true
    // 微信新客注册同样受同意门槛约束（服务端缺 consents 400）：随手机号授权一起征集。
    void loadConsentsRequired()
    return
  }
  if (result.outcome === 'logged-in') {
    await loadSession()
    // 邀请自动绑定（V137）：静默登录也算登录成功——weapp 用户点分享卡片进来、
    // 老客直接被签回时，深链邀请码在这里兑换（原 V56 路径保留；服务内已 syncFromStorage）。
    await redeemPendingInvite()
    return
  }
  if (result.outcome === 'failed') {
    // weapp 端没有账密兜底：渠道故障（未配 appid 的 503、网络失败）静默吞掉只会留下一张
    // 按不动的面板，所以按 errorText 如实呈现；面板保持在 empty，用户仍可点授权按钮重试。
    noteLoginError(result.error)
    errorText.value = errorTextOf(result.error, t('mini.tpl.wechat-login-is-temporarily-unavailable-try-agai'))
  }
  // suppressed / unsupported / already：停在当前态（服务内已判定，页面不动作）
}

/** 微信手机号授权回调：fresh wx.login（旧 code 已消费）+ phoneCode 重发 session。 */
async function onWechatPhone(e: { detail?: { code?: string } }): Promise<void> {
  const phoneCode = e.detail?.code
  if (!phoneCode || wechatBusy.value) return
  wechatBusy.value = true
  errorText.value = ''
  try {
    // 微信授权手机号即注册新账号：与账密注册同一同意门槛，未全部勾选不发请求。
    if (consentsState.value !== 'ready') {
      errorText.value = t('mini.auth.consentUnavailable')
      return
    }
    if (!consentsAllAgreed()) {
      errorText.value = t('mini.auth.consentUnchecked')
      return
    }
    const loginResult = await Taro.login()
    const consents = consentsRequired.value.map((doc) => ({ docKey: doc.docKey, version: doc.version }))
    const tokens: AuthTokens = await wechatSession(loginResult.code, phoneCode, { skipRetry: true }, consents)
    tokenStore.saveTokens(tokens)
    sessionStore.syncFromStorage()
    // 手机号授权注册/登录成功：解除登出抑制
    clearLoginSuppression()
    await loadSession()
    // 邀请自动绑定（V137）：微信手机号授权登录成功同样兑换（weapp 分享卡片链路）
    await redeemPendingInvite()
    redirectAfterLogin()
  } catch (cause) {
    noteLoginError(cause)
    errorText.value = errorTextOf(cause, t('mini.tpl.wechat-phone-authorization-failed-sign-in-with-a'))
    state.value = 'empty'
  } finally {
    wechatBusy.value = false
  }
}

function openVerificationHelp(): void {
  Taro.navigateTo({ url: '/v2/pages/help/index' }).catch(() => undefined)
}

function openVerificationHistory(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/verification/index' })
}

async function handleVerify(): Promise<void> {
  if (!acceptsLoadedVerification()) return
  if (!showVerifyEntry.value || !canSubmitVerify.value || verifying.value) return
  const current = operation()
  verifying.value = true
  verifyFeedback.value = ''
  // 新一次受理会换新的上传槽：上一轮的重签槽与材料状态随之作废
  reissuedSlot.value = null
  materialState.value = 'idle'
  materialError.value = ''
  try {
    const submitted = await submitVerification({
      studentNumber: verifyForm.value.studentNumber.trim(),
      verificationType: VERIFICATION_TYPES[verificationTypeIndex.value],
    }, { skipRetry: true, ...forumWriteOptions(current) })
    if (!current()) return
    verification.value = submitted
    verifyOk.value = true
    // 材料改为"申请后由服务端签发一次性上传槽"：拿到 uploadUrl 才提示去上传，否则只说在审。
    verifyFeedback.value = t('mini.verification.materialMissing')
  } catch (cause) {
    if (!current()) return
    verifyOk.value = false
    if (cause instanceof V2ApiError && cause.code === 'STUDENT_VERIFICATION_DISABLED') {
      intake.value = false
      verifyFeedback.value = t('mini.verification.intakeClosed')
      return
    }
    verifyFeedback.value = cause instanceof V2ApiError && cause.code === 'STUDENT_VERIFICATION_DUPLICATE'
      ? t('mini.tpl.a-verification-is-already-pending-or-approved-do')
      : errorTextOf(cause, t('mini.tpl.submission-failed-try-again-later'))
  } finally {
    if (current()) verifying.value = false
  }
}

async function handleLogout(): Promise<void> {
  verificationEpoch++
  try {
    await logout({ scope: 'CURRENT_SESSION' }, { skipRetry: true }).catch(() => undefined)
  } finally {
    tokenStore.clear()
    sessionStore.reset()
    // 退出后旧租户读缓存整体失效，避免下个账号读到上一账号的数据
    apiClient.clearCache()
    // M6：搜索历史存在本地 storage，退出时一并清掉，避免下一个账号看到上一个账号的搜索词
    try { Taro.removeStorageSync('v2_search_history') } catch { /* 存储不可用静默 */ }
    // S1：reLaunch 回 auth 页后，onMounted 不得再静默 wechat 登录把用户登回来
    // （抑制标志收编进 silent-login 服务，auth/settings/security 登出路径共用）
    markLoggedOut()
    currentUser.value = null
    verification.value = null
    state.value = 'empty'
    // 栈下层页面（profile 等）还带着已登录的旧 UI：reLaunch 清掉整个页面栈，
    // 避免用户返回时看到"已退出但页面还是旧账号"的残留态。
    void Taro.reLaunch({ url: '/v2/pages/auth/index' }).catch(() => undefined)
  }
}

/** 供测试与页面栈外部观察五态。 */
defineExpose({
  state,
  errorText,
  loginErrorCode,
  goAppeal,
  currentUser,
  wechatNeedPhone,
  silentWechatLogin,
  onWechatPhone,
  verification,
  verificationLabel,
  showVerifyEntry,
  verifying,
  verifyFeedback,
  mode,
  regForm,
  registering,
  registerFeedback,
  registerOk,
  canRegister,
  campuses,
  campusesState,
  selectedSchoolId,
  manualSchoolId,
  locating,
  schoolIdReady,
  selectCampus,
  loadCampuses,
  reloadCampuses,
  handleNearestCampus,
  handleRegister,
  captcha,
  captchaCode,
  loadCaptcha,
  recoverForm,
  recoverCaptcha,
  recoverCaptchaCode,
  recoverChallenge,
  recoverAnswers,
  recoverNewPassword,
  recoverBusy,
  switchMode,
  handleRecoverChallenge,
  handleRecoverReset,
  loadRecoverCaptcha,
  materialState,
  materialError,
  pendingUploadUrl,
  reissuedSlot,
  activeSlot,
  slotExpired,
  slotUsable,
  isPendingVerification,
  showMaterialCard,
  reissuing,
  reissueError,
  handleReissueUploadUrl,
  loadSession,
  handleLogin,
  handleVerify,
  chooseAndUploadMaterial,
  handleLogout,
  // 邀请自动绑定（V137）：供测试与页面栈外观察
  stashPendingInviteCode,
  takePendingInviteCode,
  redeemPendingInvite,
  IDENTITY_PATHS,
})

onMounted(() => {
  // 邀请自动绑定（V137）：进页先把路由参数 invite 落 storage——哪怕用户此刻已登录/
  // 后续注册再登录，键都在，登录/注册成功路径会取出兑换。
  stashPendingInviteCode()
  // R-15 收尾：登录态只读自 session store（与既有 token 封装同源），不再由页面直读 token。
  sessionStore.syncFromStorage()
  if (sessionStore.authenticated) {
    void loadSession()
    return
  }
  state.value = 'empty'
  if (feigeWeappRuntime) {
    // 微信无感登陆（V56）：weapp 的唯一登录入口。S1 抑制在服务内判定：
    // 登出后 markLoggedOut() 让本页静默尝试返回 suppressed，停在"微信一键登录"按钮态。
    void silentWechatLogin()
  } else {
    // 图形验证码（V71）：H5 账密表单的必填项，进入表单即拉图
    void loadCaptcha()
  }
})
</script>

<style lang="scss">
.v2-auth {
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--feige-ag);
  padding: 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__panel { display: flex; flex-direction: column; gap: 24rpx; }
  &__brand {
    display: flex; flex-direction: column; align-items: center; gap: 14rpx;
    padding: 60rpx 0 40rpx;
  }
  &__brand-mark {
    width: 128rpx; height: 128rpx; border-radius: var(--feige-radius-xl);
    background: var(--feige-primary-grad);
    display: flex; align-items: center; justify-content: center;
    margin-bottom: 10rpx;
  }
  &__brand-glyph { width: 60rpx; height: 60rpx; }
  &__title { font-size: calc(42rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__subtitle { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__form-card {
    padding: 8rpx 0;
    display: flex; flex-direction: column; gap: 22rpx;
  }
  &__mode-tabs {
    display: flex; gap: 6rpx; padding: 6rpx;
    background: var(--feige-surface-muted);
    border-radius: var(--feige-radius-full);
  }
  &__mode-tab {
    flex: 1; text-align: center; padding: 14rpx 0;
    border-radius: var(--feige-radius-full);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    color: var(--feige-text-secondary);
    &--active { background: var(--feige-surface); color: var(--feige-text); }
  }
  &__card {
    padding: 28rpx 0;
    display: flex; flex-direction: column; gap: 16rpx;
    &--verify { border: 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
  }
  &__card--me { flex-direction: row; align-items: center; gap: 22rpx; padding: 20rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
  &__me-main { display: flex; flex-direction: column; gap: 8rpx; min-width: 0; }
  &__nickname { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
  &__history-link { margin-top: 12rpx; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
  &__section { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__forgot {
    text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1));
    color: var(--feige-primary); padding: 4rpx 0;
  }
  &__field { display: flex; flex-direction: column; gap: 8rpx; }
  &__field-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text-secondary); }
  /* 占位壳：H5 下 input 没有内层 <input>，placeholder 不渲染（7.补.42）。
     壳只负责定位，宽度与下划线仍由 __input 画，视觉不变。 */
  &__phw { position: relative; display: flex; flex-direction: column; }
  &__phw--captcha { flex: 1; min-width: 0; }
  &__input {
    min-height: 80rpx; padding: 8rpx 0; box-sizing: border-box;
    /* H5：taro-input-core 是 46px 高盒，行高只有一半会让文字贴顶——flex 垂直居中并穿透内层 input */
    display: flex; align-items: center;
    background: transparent;
    border: 0;
    border-bottom: var(--feige-divider-width) solid var(--feige-divider-color);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); color: var(--feige-text);
    input {
      flex: 1; min-width: 0; height: 100%; padding: 0; margin: 0;
      background: transparent; border: 0; outline: none;
      font: inherit; color: var(--feige-text);
      &::placeholder { color: var(--feige-text-tertiary); }
    }
  }
  &__input--picker { line-height: 80rpx; }
  &__captcha { display: flex; gap: 16rpx; align-items: flex-end; }
  &__captcha-input { flex: 1; min-width: 0; }
  &__captcha-image {
    width: 220rpx; height: 80rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); flex-shrink: 0;
  }
  &__captcha-loading {
    display: flex; align-items: center; justify-content: center;
    color: var(--feige-text-placeholder); font-size: calc(26rpx * var(--feige-font-scale, 1));
  }
  &__primary {
  text-align: center;
    height: 84rpx; line-height: 84rpx; background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    margin-top: 8rpx;
    &::after { border: 0; }
    &:active { transform: scale(0.98); background: var(--feige-cta-press); }
    &[disabled] { opacity: 1; background: var(--feige-surface-muted); color: var(--feige-text-secondary); }
  }
  /* 微信手机号授权按钮（V56，weapp NEED_PHONE 分支）——微信绿为平台品牌色，保留 */
  &__wechat-btn {
  text-align: center;
    height: 84rpx; line-height: 84rpx; background: #07c160; color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__ghost {
  text-align: center;
    height: 84rpx; line-height: 84rpx; background: var(--feige-surface-muted); color: var(--feige-text);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1));
    box-shadow: none;
    &::after { border: 0; }
  }
  &__error { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__ok { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-success-text); }
  /* 注册选校：校区 chip 单选 + 就近建议 + 列表不可用回退 */
  &__campus-list { display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__campus-chip {
    padding: 14rpx 26rpx; border-radius: var(--feige-radius-full);
    background: var(--feige-surface-muted); border: 0;
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary);
    &--active {
      background: var(--feige-text); color: var(--feige-ag); font-weight: 600;
    }
  }
  &__campus-hint { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__campus-unavailable { color: var(--feige-danger-text); }
  &__campus-retry { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }

  // V-20 同意闭环
  &__consents { display: flex; flex-direction: column; gap: 12rpx; padding: 8rpx 0; }
  &__consent-row { display: flex; align-items: flex-start; gap: 12rpx; }
  &__consent-check { display: flex; align-items: center; gap: 10rpx; }
  &__consent-box {
    width: 34rpx; height: 34rpx; border-radius: var(--feige-radius-xs); border: 2rpx solid var(--feige-text-tertiary);
    display: flex; align-items: center; justify-content: center;
    font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-on-cta);
  }
  &__consent-box--on { background: var(--feige-primary); border-color: var(--feige-primary); }
  &__consent-label { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.5; }
  &__consent-link { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); text-decoration: underline; }
}
</style>
