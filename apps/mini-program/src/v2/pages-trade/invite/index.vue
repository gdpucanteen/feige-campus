<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- 整页低代码宿主：invite-lowcode 已发布 → 渲染整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="invite-lowcode">
  <view class="v2-invite">
    <LowcodeShell page-key="invite-shell" />
    <!-- 公共页头（FeigeTopbar）：全站二级页统一 88rpx 高 / 32rpx 居中标题 -->
    <FeigeTopbar :title="t('mini.invite.title')" />
    <view class="v2-invite__hero">
      <text class="v2-invite__intro">{{ t('mini.invite.intro') }}</text>
    </view>

    <feige-loading v-if="phase === 'loading'" />
    <FeigeErrorPhase v-else-if="phase === 'error'" :text="t('mini.invite.loadFailed')" @retry="load" />
    <template v-else>
      <view class="v2-invite__stats">
        <view class="v2-invite__stat">
          <text class="v2-invite__stat-value">{{ summary?.invitedCount ?? 0 }}</text>
          <text class="v2-invite__stat-label">{{ t('mini.invite.statsInvited') }}</text>
        </view>
        <view class="v2-invite__stat">
          <text class="v2-invite__stat-value">{{ summary?.pointsEarned ?? 0 }}</text>
          <text class="v2-invite__stat-label">{{ t('mini.invite.statsPoints') }}</text>
        </view>
      </view>

      <view class="v2-invite__card">
        <text class="v2-invite__card-title">{{ t('mini.invite.myCode') }}</text>
        <template v-if="code">
          <text class="v2-invite__code" user-select>{{ code.code }}</text>
          <text class="v2-invite__meta">
            {{ t('mini.invite.usedOf', { used: code.usedCount, max: code.maxUses }) }}
          </text>
          <view class="v2-invite__actions">
            <button class="v2-invite__btn v2-invite__btn--primary" @tap="copyCode">{{ t('mini.invite.copy') }}</button>
            <button class="v2-invite__btn v2-invite__btn--ghost" :disabled="busy" @tap="refreshCode">
              {{ busy ? t('mini.common.processing') : t('mini.invite.refresh') }}
            </button>
            <!-- 海报按钮 fail-closed（V137）：构造不出有效 H5 链接（weapp 未注入 TARO_APP_H5_ORIGIN）
                 时整颗按钮不渲染，只留一行说明——绝不产指向占位域名的死链二维码。 -->
            <button
              v-if="posterAvailable"
              class="v2-invite__btn v2-invite__btn--ghost"
              :disabled="posterBusy"
              @tap="openPoster"
            >{{ posterBusy ? t('mini.common.processing') : t('mini.invite.posterBtn') }}</button>
          </view>
          <text v-if="posterUnavailable" class="v2-invite__hint">{{ t('mini.invite.posterUnavailable') }}</text>
        </template>
        <template v-else>
          <text class="v2-invite__empty">{{ t('mini.invite.noCode') }}</text>
          <button class="v2-invite__btn v2-invite__btn--primary" :disabled="busy" @tap="refreshCode">
            {{ busy ? t('mini.common.processing') : t('mini.invite.generate') }}
          </button>
        </template>
      </view>

      <view class="v2-invite__card">
        <view class="v2-invite__card-head">
          <text class="v2-invite__card-title">{{ t('mini.invite.tierTitle') }}</text>
          <text v-if="allTiersAchieved" class="v2-invite__tier-alldone">{{ t('mini.invite.tierAllDone') }}</text>
        </view>
        <view v-for="tier in tiers" :key="tier.tier" class="v2-invite__tier">
          <view class="v2-invite__tier-line">
            <text class="v2-invite__tier-name">
              {{ t('mini.invite.tierName', { threshold: tier.threshold }) }}
            </text>
            <text class="v2-invite__tier-state" :class="{ 'v2-invite__tier-state--done': tier.achieved }">
              {{ tier.achieved ? t('mini.invite.tierAchieved') : t('mini.invite.tierPending', { left: tierLeft(tier) }) }}
            </text>
          </view>
          <view class="v2-invite__tier-bar">
            <view class="v2-invite__tier-bar-fill" :style="{ width: tierWidth(tier) }" />
          </view>
          <text class="v2-invite__tier-bonus">{{ t('mini.invite.tierBonus', { points: tier.bonusPoints }) }}</text>
        </view>
      </view>

      <!-- 邀请排行榜（V140）：窗口切换 + 本校前 20 名 + 我的名次。
           独立加载：拉取失败只影响这张卡，成绩/阶梯照常展示，并给重试。 -->
      <view class="v2-invite__card">
        <view class="v2-invite__card-head">
          <text class="v2-invite__card-title">{{ t('mini.invite.boardTitle') }}</text>
          <text
            v-if="boardPhase === 'error'"
            class="v2-invite__board-retry feige-press"
            @tap="loadBoard"
          >{{ t('mini.common.retry') }}</text>
        </view>
        <view class="v2-invite__board-tabs">
          <view
            v-for="option in BOARD_WINDOWS"
            :key="option"
            class="v2-invite__board-tab"
            :class="{ 'v2-invite__board-tab--on': option === boardWindow }"
            @tap="switchBoardWindow(option)"
          >{{ t(`mini.invite.boardWindow.${option}`) }}</view>
        </view>
        <text v-if="boardPhase === 'loading'" class="v2-invite__board-hint">{{ t('mini.common.loading') }}</text>
        <text v-else-if="boardPhase === 'error'" class="v2-invite__board-hint">
          {{ t('mini.invite.boardLoadFailed') }}
        </text>
        <template v-else-if="board">
          <view
            v-for="(row, index) in board.rows"
            :key="`${row.rank}:${index}`"
            class="v2-invite__board-row"
          >
            <text class="v2-invite__board-rank" :class="{ 'v2-invite__board-rank--top': row.rank <= 3 }">
              {{ row.rank }}
            </text>
            <text class="v2-invite__board-name">
              {{ row.nicknameMasked || t('mini.invite.inviteeNameFallback') }}
            </text>
            <text class="v2-invite__board-count">{{ t('mini.invite.boardCount', { count: row.invitedCount }) }}</text>
          </view>
          <text v-if="board.rows.length === 0" class="v2-invite__board-hint">{{ t('mini.invite.boardEmpty') }}</text>
          <text class="v2-invite__board-mine">
            {{ board.myRank > 0
              ? t('mini.invite.boardMyRank', { rank: board.myRank, count: board.myInvitedCount })
              : t('mini.invite.boardMyNone') }}
          </text>
        </template>
      </view>

      <!-- 被邀请人任务进度（V137）：每位被邀请人一行，tasks 与 /tasks/today 同口径。
           独立加载：拉取失败不拖垮整页（成绩/阶梯照常展示），给出重试。 -->
      <view v-if="invitedCount > 0" class="v2-invite__card">
        <view class="v2-invite__card-head">
          <text class="v2-invite__card-title">{{ t('mini.invite.inviteesTitle') }}</text>
          <text
            v-if="inviteesPhase === 'error'"
            class="v2-invite__invitees-retry feige-press"
            @tap="loadInvitees"
          >{{ t('mini.common.retry') }}</text>
        </view>
        <text v-if="inviteesPhase === 'loading'" class="v2-invite__invitees-hint">{{ t('mini.common.loading') }}</text>
        <text v-else-if="inviteesPhase === 'error'" class="v2-invite__invitees-hint">
          {{ t('mini.invite.inviteesLoadFailed') }}
        </text>
        <template v-else>
          <view v-for="row in invitees" :key="row.inviteeId" class="v2-invite__invitee">
            <view class="v2-invite__invitee-line">
              <text class="v2-invite__invitee-name">
                {{ row.nicknameMasked || t('mini.invite.inviteeNameFallback') }}
              </text>
              <text class="v2-invite__invitee-date">{{ formatDateTime(row.redeemedAt) }}</text>
            </view>
            <view class="v2-invite__invitee-tasks">
              <view
                v-for="task in row.tasks"
                :key="task.code"
                class="v2-invite__task-chip"
                :class="{ 'v2-invite__task-chip--done': task.completed }"
              >
                <text class="v2-invite__task-chip-text">{{ inviteeTaskName(task.code) }}</text>
                <text class="v2-invite__task-chip-points">
                  {{ task.completed ? (task.claimed ? t('mini.tasks.claimed') : t('mini.invite.taskUnclaimed')) : t('mini.tasks.progress', { current: Math.min(task.progress, task.target), target: task.target }) }}
                </text>
              </view>
            </view>
            <text class="v2-invite__invitee-todo">{{ inviteeTodoText(row) }}</text>
          </view>
          <text v-if="invitees.length === 0" class="v2-invite__invitees-hint">
            {{ t('mini.invite.inviteesEmpty') }}
          </text>
        </template>
      </view>

      <view class="v2-invite__card">
        <text class="v2-invite__card-title">{{ t('mini.invite.redeemTitle') }}</text>
        <input v-model="redeemInput" placeholder-class="feige-ph"
          cursor-spacing="20"
          class="v2-invite__input"
          :placeholder="t('mini.invite.redeemPlaceholder')"
          maxlength="16"
          @confirm="redeem"
        />
        <button class="v2-invite__btn v2-invite__btn--primary" :disabled="busy || redeemInput.trim() === ''" @tap="redeem">
          {{ busy ? t('mini.common.processing') : t('mini.invite.redeemBtn') }}
        </button>
        <text v-if="redeemHint" class="v2-invite__hint">{{ redeemHint }}</text>
      </view>

      <text class="v2-invite__note">{{ t('mini.invite.note') }}</text>
    </template>

    <!-- 邀请海报（V137）：H5 = canvas 合成后出 dataURL 预览；weapp = canvas 2d 节点现画即预览。
         产物都是"品牌名 + 邀请码 + 二维码 + 引导文案"，见 paintInvitePoster。 -->
    <view v-if="posterOpen" class="v2-invite__poster-mask" @tap="closePoster">
      <scroll-view class="v2-invite__poster-panel" scroll-y :show-scrollbar="false" @tap.stop>
        <text class="v2-invite__poster-title">{{ t('mini.invite.posterTitle') }}</text>
        <canvas v-if="isWeapp" id="invitePosterCanvas" type="2d" class="v2-invite__poster-canvas v2-invite__poster-canvas--draw" />
        <image
          v-else-if="posterDataUrl"
          class="v2-invite__poster-canvas"
          :src="posterDataUrl"
          mode="widthFix"
        />
        <view v-else class="v2-invite__poster-canvas v2-invite__poster-loading">
          <text>{{ t('mini.tpl.generating-poster') }}</text>
        </view>
        <view class="v2-invite__actions">
          <button class="v2-invite__btn v2-invite__btn--primary" @tap="savePoster">
            {{ t('mini.invite.posterSave') }}
          </button>
          <button class="v2-invite__btn v2-invite__btn--ghost" @tap="closePoster">
            {{ t('mini.invite.posterClose') }}
          </button>
        </view>
        <text class="v2-invite__hint">{{ t('mini.invite.posterSaveHint') }}</text>
      </scroll-view>
    </view>
  </view>
  </LowcodeShell>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
/**
 * V2 邀请同学页（V133 建码/兑换 + V136 阶梯 + V137 被邀请人进度与海报 + V140 排行榜）。
 *
 * <p>V137 新增两块：
 * <ul>
 *   <li><b>被邀请人任务进度</b>：GET /invites/me/invitees，推广者看每位被邀请人
 *       "还差什么任务"；服务端昵称已掩码，前端只照画；</li>
 *   <li><b>邀请海报</b>：品牌名 + 邀请码 + 二维码（邀请深链）+ "扫码和我做同学"。
 *       H5 走 document canvas 合成 dataURL 预览 + a[download] 保存；weapp 走 canvas 2d
 *       节点现画（QRCode.create 模块矩阵）+ saveImageToPhotosAlbum。链接由
 *       {@link buildInviteLink} 构造，构造不出（weapp 未注入 TARO_APP_H5_ORIGIN）时
 *       海报按钮 fail-closed 隐藏并说明，绝不画占位域名死链。</li>
 * </ul>
 */
import { computed, onMounted, ref } from 'vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import Taro, { useShareAppMessage } from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'
import FeigeTopbar from '../../pages/shared/FeigeTopbar.vue'
import {
  ensureMyInviteCode,
  getInviteLeaderboard,
  getMyInvite,
  getMyInviteeProgress,
  redeemInviteCode,
  type InviteCode,
  type InviteeProgressView,
  type InviteLeaderboard,
  type InviteLeaderboardWindow,
  type InviteSummary,
  type InviteTierProgress,
} from '../../services/api/growth'
import { errorTextOf, formatDateTime } from '../../pages/shared/page-utils'
import { copyText, copyFailureHint } from '../../shared/clipboard'
import { buildInviteLink } from '../../shared/share-link'
import { downloadH5Poster, saveWeappCanvasPoster } from '../../shared/poster/poster-save'
import {
  POSTER_H,
  POSTER_W,
  paintBrandHeader,
  paintQrFallbackText,
  paintQrMatrix,
  type PosterCtx,
} from '../../shared/poster/poster-shared'

const { t } = useMiniI18n()
usePageTitle('mini.invite.title')
const isWeapp = process.env.TARO_ENV === 'weapp'

const phase = ref<'loading' | 'success' | 'error'>('loading')
const summary = ref<InviteSummary | null>(null)
const code = ref<InviteCode | null>(null)
const redeemInput = ref('')
const redeemHint = ref('')
const busy = ref(false)

/** 档位整量来自服务端（策略不在前端复刻）；未下发时不画空卡。 */
const tiers = computed<InviteTierProgress[]>(() => summary.value?.tiers ?? [])
const invitedCount = computed(() => summary.value?.invitedCount ?? 0)
const allTiersAchieved = computed(() => tiers.value.length > 0 && tiers.value.every((row) => row.achieved))

/** 还差几人：已达成的档不走这条路（显示"已达成"）。 */
function tierLeft(tier: InviteTierProgress): number {
  return Math.max(0, tier.threshold - invitedCount.value)
}

/** 进度条宽度：达成即满格，未达成按人数/门槛折算并封顶。 */
function tierWidth(tier: InviteTierProgress): string {
  if (tier.achieved) return '100%'
  if (tier.threshold <= 0) return '100%'
  return `${Math.min(100, Math.round((invitedCount.value / tier.threshold) * 100))}%`
}

// ------------------------------------------------------------------ 被邀请人进度（V137）

const invitees = ref<InviteeProgressView[]>([])
const inviteesPhase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')

async function loadInvitees(): Promise<void> {
  if (invitedCount.value <= 0) return
  inviteesPhase.value = 'loading'
  try {
    const rows = await getMyInviteeProgress()
    invitees.value = Array.isArray(rows) ? rows : []
    inviteesPhase.value = 'ready'
  } catch {
    inviteesPhase.value = 'error'
  }
}

/** 任务名走既有 mini.tasks.name.* 词表（六码固定，四语言已对齐）。 */
function inviteeTaskName(codeText: string): string {
  return t(`mini.tasks.name.${codeText}`)
}

/** "还差什么任务"一句话：未完成任务名逗号相连；全部完成给完成文案（claimed 不影响"完成"）。 */
function inviteeTodoText(row: InviteeProgressView): string {
  const missing = row.tasks.filter((task) => !task.completed).map((task) => inviteeTaskName(task.code))
  if (missing.length === 0) return t('mini.invite.inviteeAllDone')
  return t('mini.invite.inviteeTodo', { names: missing.join(t('mini.invite.taskJoin')) })
}

// ------------------------------------------------------------------ 邀请排行榜（V140）

/** 窗口词表与契约 InviteLeaderboardWindow 逐字同序；顺序即 tab 顺序（近→远→总）。 */
const BOARD_WINDOWS = ['WEEK', 'MONTH', 'ALL'] as const

const board = ref<InviteLeaderboard | null>(null)
const boardWindow = ref<InviteLeaderboardWindow>('WEEK')
const boardPhase = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')

async function loadBoard(): Promise<void> {
  boardPhase.value = 'loading'
  try {
    board.value = await getInviteLeaderboard(boardWindow.value)
    boardPhase.value = 'ready'
  } catch {
    boardPhase.value = 'error'
  }
}

/**
 * 切窗口：同名窗口不重发（tab 连点不该打两次接口），加载中直接忽略——
 * 两条响应交错时后到的那条会盖掉前一条，界面就会出现"选中周榜、画的是总榜"。
 */
async function switchBoardWindow(next: InviteLeaderboardWindow): Promise<void> {
  if (next === boardWindow.value || boardPhase.value === 'loading') return
  boardWindow.value = next
  await loadBoard()
}

// ------------------------------------------------------------------ 邀请海报（V137）

const posterOpen = ref(false)
const posterBusy = ref(false)
const posterDataUrl = ref('')

/** 邀请深链：auth 页挂 invite 参数，登录/注册成功后自动兑换（先到先得）。 */
const inviteLink = computed(() => (code.value ? buildInviteLink(code.value.code) : null))
/** 海报按钮可见 = 有码且链接构造得出来（H5 恒可构造；weapp 取决于 TARO_APP_H5_ORIGIN）。 */
const posterAvailable = computed(() => inviteLink.value !== null)
/** fail-closed 说明条：有码但链接构造不出来（weapp 未注入 H5 域名）才出现。 */
const posterUnavailable = computed(() => code.value !== null && inviteLink.value === null)

async function load(): Promise<void> {
  phase.value = 'loading'
  try {
    summary.value = await getMyInvite()
    code.value = summary.value.code ?? null
    phase.value = 'success'
    void loadInvitees()
    void loadBoard()
  } catch {
    phase.value = 'error'
  }
}

async function refreshCode(): Promise<void> {
  if (busy.value) return
  busy.value = true
  try {
    code.value = await ensureMyInviteCode()
    feigeToast(t('mini.invite.codeReady'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.invite.codeFailed')))
  } finally {
    busy.value = false
  }
}

async function copyCode(): Promise<void> {
  if (!code.value) return
  const outcome = await copyText(code.value.code)
  feigeToast(outcome.copied ? t('mini.invite.copied') : copyFailureHint(outcome.reason))
}

async function redeem(): Promise<void> {
  if (busy.value || redeemInput.value.trim() === '') return
  busy.value = true
  redeemHint.value = ''
  try {
    const result = await redeemInviteCode(redeemInput.value.trim())
    // 阶梯奖是给邀请人（对方）的，如实说清楚，不让被邀请人误以为自己多拿了分
    const own = t('mini.invite.redeemRewards', { points: result.inviteeRewardPoints })
    redeemHint.value = result.tierBonusPoints > 0
      ? `${own} · ${t('mini.invite.tierBonusForInviter', { points: result.tierBonusPoints })}`
      : own
    redeemInput.value = ''
    await load()
  } catch (cause) {
    redeemHint.value = errorTextOf(cause, t('mini.invite.redeemFailed'))
  } finally {
    busy.value = false
  }
}

// ---------- 海报绘制（两端同布局；qrcode 按需动态加载，不进主包 chunk） ----------

/** 二维码在海报上的位置：水平居中，位于邀请码文本与引导文案之间。 */
const POSTER_QR_INVITE_X = (POSTER_W - 216) / 2
const POSTER_QR_INVITE_Y = 330

/** 海报共用绘制：白底 + 品牌头 + 邀请码 + 二维码（端侧回调画）+ 引导文案。 */
function paintInvitePoster(ctx: PosterCtx, drawQr: (c: PosterCtx) => void): void {
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, POSTER_W, POSTER_H)
  paintBrandHeader(ctx, POSTER_W, t('mini.tpl.feige-campus'), t('mini.invite.title'))
  // 邀请码文本（canvas 无字距 API，按字符手绘拉开）
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 24px sans-serif'
  ctx.textAlign = 'center'
  ctx.fillText(t('mini.invite.myCode'), POSTER_W / 2, 190)
  ctx.fillStyle = '#141414'
  ctx.font = '700 56px monospace'
  ctx.fillText(code.value?.code ?? '', POSTER_W / 2, 262)
  drawQr(ctx)
  // 降级文案（paintQrFallbackText）会把对齐改回 left：引导文案要居中，画前重设
  ctx.textAlign = 'center'
  ctx.fillStyle = '#141414'
  ctx.font = '700 30px sans-serif'
  ctx.fillText(t('mini.invite.posterGuide'), POSTER_W / 2, 640)
  ctx.textAlign = 'left'
}

/** H5：QRCode.toDataURL 出图 → Image 画入 → 整幅 toDataURL 预览。二维码失败留降级文案，海报仍出。 */
function drawH5Poster(): void {
  const canvas = document.createElement('canvas')
  canvas.width = POSTER_W
  canvas.height = POSTER_H
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  const link = inviteLink.value ?? ''
  const done = (): void => { posterDataUrl.value = canvas.toDataURL('image/png') }
  import('qrcode')
    .then(({ default: QRCode }) =>
      QRCode.toDataURL(link, { margin: 2, width: 360, color: { dark: '#141414', light: '#ffffff' } }))
    .then((qrUrl) => {
      const qrImg = new Image()
      qrImg.onload = () => {
        ctx.drawImage(qrImg, POSTER_QR_INVITE_X, POSTER_QR_INVITE_Y, 216, 216)
        done()
      }
      qrImg.onerror = () => {
        paintQrFallbackText(ctx, POSTER_H, t('mini.invite.posterQrFailed'))
        done()
      }
      qrImg.src = qrUrl
    })
    .catch(() => {
      paintQrFallbackText(ctx, POSTER_H, t('mini.invite.posterQrFailed'))
      done()
    })
  paintInvitePoster(ctx, () => undefined)
}

/**
 * weapp：canvas 2d 节点现画即预览。二维码直接画模块矩阵（QRCode.create 纯 JS 无 DOM 依赖），
 * 加载失败走降级文案，海报仍出（与 feed 海报同一套口径）。
 */
function drawWeappPoster(): void {
  Taro.createSelectorQuery()
    .select('#invitePosterCanvas')
    .fields({ node: true, size: true })
    .exec(async (res) => {
      const canvas = (res?.[0] as
        | { node?: { width: number; height: number; getContext: (type: '2d') => PosterCtx } }
        | undefined)?.node
      if (!canvas) return
      const dpr = Taro.getSystemInfoSync().pixelRatio || 2
      canvas.width = POSTER_W * dpr
      canvas.height = POSTER_H * dpr
      const ctx = canvas.getContext('2d')
      ctx.scale(dpr, dpr)
      const link = inviteLink.value ?? ''
      let QRCode: typeof import('qrcode') | undefined
      try {
        QRCode = await import('qrcode')
      } catch { /* 走 drawQr 的降级文案分支 */ }
      const drawQr = (): void => {
        try {
          if (!QRCode) throw new Error('qrcode unavailable')
          const qr = QRCode.create(link)
          paintQrMatrix(ctx, qr.modules, 216, POSTER_QR_INVITE_X, POSTER_QR_INVITE_Y)
        } catch {
          paintQrFallbackText(ctx, POSTER_H, t('mini.invite.posterQrFailed'))
        }
      }
      paintInvitePoster(ctx, drawQr)
    })
}

/** 打开海报：先置 busy，weapp 等 canvas 节点渲染完成再画；H5 直接合成 dataURL。 */
function openPoster(): void {
  if (!posterAvailable.value || posterBusy.value) return
  posterBusy.value = true
  posterDataUrl.value = ''
  posterOpen.value = true
  if (isWeapp) {
    // 面板 v-if 渲染 canvas 后再取节点绘制（feed 海报同款等待）
    Taro.nextTick(() => setTimeout(() => {
      drawWeappPoster()
      posterBusy.value = false
    }, 120))
    return
  }
  drawH5Poster()
  posterBusy.value = false
}

function closePoster(): void {
  posterOpen.value = false
  posterDataUrl.value = ''
}

/** 保存分流：H5 = a[download]（失败/空图提示长按保存）；weapp = canvas 出图存相册（权限拒绝如实提示）。 */
function savePoster(): void {
  if (isWeapp) {
    Taro.createSelectorQuery()
      .select('#invitePosterCanvas')
      .fields({ node: true })
      .exec((res) => {
        const canvas = (res?.[0] as { node?: unknown } | undefined)?.node
        if (!canvas) {
          feigeToast(t('mini.invite.posterNotReady'))
          return
        }
        void saveWeappCanvasPoster(canvas, {
          saved: t('mini.invite.posterSaved'),
          saveFailed: t('mini.invite.posterSaveFailed'),
        })
      })
    return
  }
  if (!posterDataUrl.value) {
    // H5 图还没合成完（或失败）：不伪装成功，提示长按或稍后重试
    feigeToast(t('mini.invite.posterNotReady'))
    return
  }
  downloadH5Poster(posterDataUrl.value, 'feige-invite-poster.png', t('mini.invite.posterSaved'))
}

// ---------- weapp 分享卡片（分享路径直接落 auth 页并带 invite 参数，登录/注册后自动绑定） ----------

useShareAppMessage(() => {
  const current = code.value
  if (!current) return { title: t('mini.invite.title'), path: '/v2/pages-trade/invite/index' }
  return {
    title: t('mini.invite.shareTitle'),
    path: `/v2/pages/auth/index?invite=${encodeURIComponent(current.code)}`,
  }
})

onMounted(() => { void load() })

defineExpose({
  phase, summary, code, redeemInput, redeemHint, busy, tiers, invitedCount, allTiersAchieved,
  tierLeft, tierWidth, load, refreshCode, copyCode, redeem,
  invitees, inviteesPhase, loadInvitees, inviteeTodoText, inviteeTaskName,
  BOARD_WINDOWS, board, boardWindow, boardPhase, loadBoard, switchBoardWindow,
  posterOpen, posterBusy, posterDataUrl, posterAvailable, posterUnavailable,
  openPoster, closePoster, savePoster,
})
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
</script>

<style scoped>
.v2-invite { min-height: 100vh; min-height: 100dvh; padding: 0 28rpx calc(48rpx + env(safe-area-inset-bottom)); background: var(--feige-bg); box-sizing: border-box; }
.v2-invite__hero { padding: 8rpx 4rpx 20rpx; display: flex; flex-direction: column; gap: 8rpx; }
.v2-invite__intro { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-invite__stats { display: flex; gap: 16rpx; margin-bottom: 20rpx; }
.v2-invite__stat { flex: 1; padding: 20rpx; border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; flex-direction: column; gap: 6rpx; }
.v2-invite__stat-value { font-size: calc(40rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }
.v2-invite__stat-label { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-invite__card { margin-bottom: 20rpx; padding: var(--feige-card-pad); border-radius: var(--feige-radius-md); border: 1PX solid var(--feige-border-strong); background: var(--feige-surface); display: flex; flex-direction: column; gap: 14rpx; }
.v2-invite__card-title { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
.v2-invite__code { font-size: calc(52rpx * var(--feige-font-scale, 1)); font-weight: 800; letter-spacing: 8rpx; color: var(--feige-primary); font-family: monospace; }
.v2-invite__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-invite__card-head { display: flex; flex-direction: row; align-items: center; justify-content: space-between; }
.v2-invite__tier { display: flex; flex-direction: column; gap: 6rpx; }
.v2-invite__tier-line { display: flex; flex-direction: row; align-items: center; justify-content: space-between; }
.v2-invite__tier-name { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-invite__tier-state { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-invite__tier-state--done { color: var(--feige-primary); }
.v2-invite__tier-bonus { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-invite__tier-alldone { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
/* 进度条是图形不是文字：高度与圆角不随字号缩放（缩放由上面三处文字自己承担） */
.v2-invite__tier-bar { height: 10rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); overflow: hidden; }
.v2-invite__tier-bar-fill { height: 100%; border-radius: var(--feige-radius-full); background: var(--feige-primary); }
.v2-invite__empty { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
/* 2026-11-01 按钮过界修复（"按钮ui有错误，过界了"）——三处叠加让按钮越出卡片：
   1) H5 taro-button-core / weapp 原生 button 自带 UA 外边距与默认边框，本页此前未归零，
      窄屏下（320px）"复制 + 刷新邀请码 + 生成邀请海报" pill 组把卡片横向撑破 →
      margin/border 归零 + box-sizing + max-width:100% + min-width:0 允许收缩；
   2) weapp button 默认 ::after 1px 描边与自定义圆角不同心（auth/feed 页均已 ::after
      归零，本页漏了）→ 一并归零；
   3) .v2-invite__actions 不换行，三个按钮加间距超出容器宽 → flex-wrap: wrap 兜底换行。 */
.v2-invite__actions { display: flex; flex-wrap: wrap; gap: 12rpx; }
.v2-invite__btn { font-size: calc(24rpx * var(--feige-font-scale, 1)); line-height: 60rpx; padding: 0 28rpx; border-radius: var(--feige-radius-full); margin: 0; border: 0; box-sizing: border-box; max-width: 100%; min-width: 0; text-align: center; }
.v2-invite__btn::after { border: 0; }
.v2-invite__btn--primary { color: var(--feige-primary-contrast); background: var(--feige-primary); }
.v2-invite__btn--ghost { color: var(--feige-text-secondary); background: var(--feige-surface-muted); }
.v2-invite__input { height: 72rpx; padding: 0 20rpx; border-radius: var(--feige-radius-sm); background: var(--feige-field-bg); font-size: calc(26rpx * var(--feige-font-scale, 1)); letter-spacing: 2rpx; color: var(--feige-text); }
.v2-invite__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-invite__note { display: block; margin-top: 8rpx; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); text-align: center; line-height: 1.5; }
/* 邀请排行榜（V140）：窗口 tab 组 + 榜单行（名次/掩码昵称/人数）+ "我的名次"一行。
   行间分隔线用相邻选择器（.row + .row）而不是 :last-of-type：卡片里 view 不止这一组，
   last-of-type 按元素类型算，真机上容易框错行；相邻选择器只画行与行之间，天然不画首尾。 */
.v2-invite__board-tabs { display: flex; flex-wrap: wrap; gap: 10rpx; }
.v2-invite__board-tab { padding: 8rpx 22rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); max-width: 100%; box-sizing: border-box; }
.v2-invite__board-tab--on { background: var(--feige-primary); color: var(--feige-primary-contrast); }
.v2-invite__board-row { display: flex; flex-direction: row; align-items: center; gap: 14rpx; padding: 10rpx 0; }
.v2-invite__board-row + .v2-invite__board-row { border-top: var(--feige-divider-width) solid var(--feige-divider-color); }
.v2-invite__board-rank { width: 44rpx; flex-shrink: 0; text-align: center; font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text-tertiary); }
.v2-invite__board-rank--top { color: var(--feige-primary); }
.v2-invite__board-name { flex: 1; min-width: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text); }
.v2-invite__board-count { flex-shrink: 0; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); }
.v2-invite__board-mine { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
.v2-invite__board-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-invite__board-retry { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
/* 被邀请人任务进度（V137）：掩码昵称行 + 六任务 chip 行 + "还差什么"一句话 */
.v2-invite__invitee { display: flex; flex-direction: column; gap: 10rpx; padding-bottom: 14rpx; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
.v2-invite__invitee:last-child { padding-bottom: 0; border-bottom: 0; }
.v2-invite__invitee-line { display: flex; flex-direction: row; align-items: center; justify-content: space-between; }
.v2-invite__invitee-name { font-size: calc(24rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); min-width: 0; }
.v2-invite__invitee-date { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); flex-shrink: 0; }
.v2-invite__invitee-tasks { display: flex; flex-wrap: wrap; gap: 10rpx; }
.v2-invite__task-chip { display: flex; flex-direction: row; align-items: center; gap: 8rpx; padding: 8rpx 18rpx; border-radius: var(--feige-radius-full); background: var(--feige-surface-muted); max-width: 100%; box-sizing: border-box; }
/* 已完成 chip 底色走 --feige-primary-soft（浅色 #efefef / 深色 12% 白），
   weapp WXSS 不支持 color-mix()，不要在页面里另写颜色函数。 */
.v2-invite__task-chip--done { background: var(--feige-primary-soft); }
.v2-invite__task-chip-text { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); min-width: 0; }
.v2-invite__task-chip--done .v2-invite__task-chip-text { color: var(--feige-primary); }
.v2-invite__task-chip-points { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); flex-shrink: 0; }
.v2-invite__invitee-todo { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5; }
.v2-invite__invitees-hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
.v2-invite__invitees-retry { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-primary); }
/* 海报浮层：mask 点击收起，panel 阻断冒泡；canvas/预览图同宽等比。
   不用 inset 简写（weapp WXSS 老基础库不识别，浮层会失效），四边显式写。 */
.v2-invite__poster-mask { position: fixed; top: 0; right: 0; bottom: 0; left: 0; background: rgba(0, 0, 0, 0.55); display: flex; align-items: center; justify-content: center; z-index: var(--feige-z-sheet-mask); padding: 40rpx; box-sizing: border-box; }
.v2-invite__poster-panel { width: 100%; max-width: 640rpx; max-height: 86vh; padding: var(--feige-card-pad-lg) var(--feige-card-pad-lg) calc(var(--feige-card-pad-lg) + env(safe-area-inset-bottom)); border-radius: var(--feige-radius-md); background: var(--feige-surface); display: flex; flex-direction: column; gap: 16rpx; box-sizing: border-box; }
.v2-invite__poster-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); text-align: center; }
.v2-invite__poster-canvas { width: 100%; border-radius: var(--feige-radius-sm); }
/* weapp 的 canvas type="2d" 默认 CSS 盒 300×150，只给宽度会留下 150px 高度，
   600×840 的邀请海报被压扁；面板内容宽恒为 640rpx - 28rpx×2 = 584rpx，等比即 818rpx。
   image（H5）走 widthFix 自适应高度，不需要这条。 */
.v2-invite__poster-canvas--draw { height: 818rpx; }
.v2-invite__poster-loading { height: 400rpx; display: flex; align-items: center; justify-content: center; color: var(--feige-text-tertiary); font-size: calc(24rpx * var(--feige-font-scale, 1)); background: var(--feige-surface-muted); }
</style>
