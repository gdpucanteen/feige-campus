<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-rider">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="phase === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>加载中…</text></view>

    <feige-error-phase v-else-if="phase === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-rider__body">
      <!-- 资格状态卡：以服务端评估为准 -->
      <view class="v2-rider__card">
        <text class="v2-rider__section">骑手资格</text>
        <template v-if="eligibility">
          <text v-if="eligibility.deniedReason" class="v2-rider__state v2-rider__state--denied">入驻申请已被驳回</text>
          <text v-else class="v2-rider__state">{{ eligibility.eligible ? '已具备接单资格' : '资格未通过' }}</text>
          <text v-if="eligibility.deniedReason" class="v2-rider__meta">驳回原因：{{ eligibility.deniedReason }}</text>
          <text v-if="eligibility.deniedReason" class="v2-rider__hint">请根据驳回原因补充或更正材料，在下方重新提交入驻申请。</text>
          <text v-for="reason in eligibility.reasons ?? []" :key="reason" class="v2-rider__meta">{{ reason }}</text>
          <text v-if="(eligibility.denialCodes ?? []).length > 0" class="v2-rider__meta">拒绝码：{{ (eligibility.denialCodes ?? []).join('、') }}</text>
          <text v-if="(eligibility.requiredDocuments ?? []).length > 0" class="v2-rider__meta">需提交：{{ docLabels(eligibility.requiredDocuments ?? []).join('、') }}</text>
          <text v-if="(eligibility.submittedDocuments ?? []).length > 0" class="v2-rider__meta">已提交：{{ docLabels(eligibility.submittedDocuments ?? []).join('、') }}</text>
          <text class="v2-rider__meta">评估时间：{{ formatDateTime(eligibility.evaluatedAt) }}</text>
          <text v-if="eligibility.riderTermsVersion" class="v2-rider__meta">平台条款版本：{{ eligibility.riderTermsVersion }}</text>
        </template>
        <text v-else class="v2-rider__meta">{{ eligibilityError || '尚无资格评估记录，提交材料后生成' }}</text>
      </view>

      <!-- 已入驻（非驳回态）：档案 + 编辑；驳回态骑手隐藏档案卡、改走下方补件重提 -->
      <template v-if="profile && !eligibility?.deniedReason">
        <view class="v2-rider__card">
          <text class="v2-rider__section">我的骑手档案</text>
          <text class="v2-rider__state">{{ RIDER_STATE_LABELS[profile.state] ?? profile.state }}</text>
          <text class="v2-rider__meta">服务区域：{{ profile.serviceAreas.join('、') || '未设置' }}</text>
          <text class="v2-rider__meta">交通工具：{{ VEHICLE_LABELS[profile.vehicleType ?? ''] ?? '未设置' }}</text>
          <text class="v2-rider__meta">在线状态：{{ profile.online ? '接单中' : '已下线' }}</text>
          <text class="v2-rider__meta">已完成：{{ profile.completedCount ?? 0 }} 单</text>
          <text v-if="profile.positiveRateBps !== undefined" class="v2-rider__meta">好评率：{{ bpsText(profile.positiveRateBps) }}</text>
          <text class="v2-rider__meta">更新时间：{{ formatDateTime(profile.updatedAt) }}</text>
        </view>

        <view class="v2-rider__card">
          <text class="v2-rider__section">编辑档案</text>
          <input v-model="serviceAreasText" class="v2-rider__input" placeholder="服务区域（逗号分隔，如：东区,西区）" />
          <view class="v2-rider__row">
            <text
              v-for="option in VEHICLE_OPTIONS"
              :key="option.value"
              class="v2-rider__option feige-press"
              :class="{ 'v2-rider__option--active': vehicleType === option.value }"
              @tap="vehicleType = option.value"
            >{{ option.label }}</text>
          </view>
          <view class="v2-rider__row feige-press" @tap="online = !online">
            <text>{{ online ? '☑' : '☐' }} 在线接单</text>
          </view>
          <!-- P2-27：这个开关现在真的决定能不能接单（此前只写不读，"已下线"是装饰性标签）。
               端上把行为语义说清楚，与 JooqRiderEligibility 的 RIDER_OFFLINE 判定同口径。 -->
          <text class="v2-rider__meta">{{ online ? '开启中：你会出现在接单广场，可以接新单' : '已关闭：你不会出现在接单广场，也无法接新单（进行中的订单不受影响）' }}</text>
          <button class="v2-rider__primary" :disabled="savingProfile" @tap="saveProfile">
            {{ savingProfile ? '保存中…' : '保存档案' }}
          </button>
          <text v-if="profileFeedback" :class="profileOk ? 'v2-rider__ok' : 'v2-rider__error'">{{ profileFeedback }}</text>
        </view>
      </template>

      <!-- 未入驻（或档案为 NONE）或被驳回：提交 / 重新提交入驻材料 -->
      <view v-else class="v2-rider__card">
        <text class="v2-rider__section">入驻材料</text>
        <text v-if="eligibility?.deniedReason" class="v2-rider__hint">已按驳回原因重新提交：补正材料并同意条款后再次提交即可。</text>
        <text class="v2-rider__hint">资质照片走 /media 直传（purpose=VERIFICATION_PROOF），提交后由平台审核。</text>
        <view v-for="doc in DOC_TYPES" :key="doc.value" class="v2-rider__doc">
          <text class="v2-rider__meta">
            {{ doc.label }}{{ (eligibility?.requiredDocuments ?? []).includes(doc.value) ? '（必需）' : '（选填）' }}
            {{ docMediaIds[doc.value] ? '· 已上传' : '' }}
          </text>
          <button
            class="v2-rider__option-btn"
            :disabled="uploadingDocType !== ''"
            @tap="pickDoc(doc.value)"
          >{{ uploadingDocType === doc.value ? '上传中…' : docMediaIds[doc.value] ? '重新上传' : '上传照片' }}</button>
        </view>
        <text v-if="docError" class="v2-rider__error">{{ docError }}</text>

        <view class="v2-rider__row feige-press" @tap="acceptedTerms = !acceptedTerms">
          <text>{{ acceptedTerms ? '☑' : '☐' }} 我已阅读并同意《骑手服务协议》（{{ riderTermsVersion || '服务端未下发条款版本' }}）</text>
        </view>
        <text v-if="!riderTermsVersion" class="v2-rider__error">服务端未下发条款版本，暂不能提交入驻申请</text>
        <button class="v2-rider__primary" :disabled="submitting || !riderTermsVersion" @tap="submitEligibility">
          {{ submitting ? '提交中…' : (eligibility?.deniedReason ? '重新提交入驻申请' : '提交入驻申请') }}
        </button>
        <text v-if="submitFeedback" :class="submitOk ? 'v2-rider__ok' : 'v2-rider__error'">{{ submitFeedback }}</text>
        <view v-for="line in serverErrorLines" :key="line">
          <text class="v2-rider__error">{{ line }}</text>
        </view>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'

/**
 * V2 平行实现：骑手入驻/档案（/api/v2/errand/riders/me[/eligibility]）。
 * 契约约束：
 *  - GET me 404 = 未入驻 → 展示材料表单；档案 state=NONE 同样允许（重新）提交材料；
 *  - RiderEligibilitySubmitRequest = documents[{type, mediaId}] + acceptedTermsVersion；
 *    材料必须真实上传（/media 三步直传，purpose=VERIFICATION_PROOF），不接受手填 mediaId；
 *  - acceptedTermsVersion 必须等于资格响应下发的 riderTermsVersion（不一致服务端 400）：
 *    客户端不猜版本号，响应没有该字段时禁用提交并如实提示，而不是编一个常量；
 *  - 已入驻走 RiderProfileUpdateRequest（serviceAreas/vehicleType/online）编辑档案。
 */
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { getMyRiderEligibility, getMyRiderProfile, submitMyRiderEligibility, updateMyRiderProfile } from '../../services/api/trade'
import type { RiderEligibility, RiderProfile } from '../../services/api/trade'
import type { components } from '@api-schema'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type RiderEligibilitySubmitInput = components['schemas']['RiderEligibilitySubmitRequest']
type RiderProfileUpdateInput = components['schemas']['RiderProfileUpdateRequest']
type DocType = RiderEligibilitySubmitInput['documents'][number]['type']

const DOC_TYPES = [
  { value: 'STUDENT_CARD', label: '学生证' },
  { value: 'ID_CARD', label: '身份证' },
  { value: 'HEALTH_CODE', label: '健康码' },
  { value: 'VEHICLE_LICENSE', label: '车辆行驶证' },
] as const

const VEHICLE_OPTIONS = [
  { value: 'ON_FOOT', label: '步行' },
  { value: 'BICYCLE', label: '自行车' },
  { value: 'ELECTRIC', label: '电动车' },
  { value: 'CAR', label: '汽车' },
] as const

const RIDER_STATE_LABELS: Record<string, string> = {
  NONE: '未提交材料',
  PENDING: '审核中',
  ACTIVE: '正常接单',
  SUSPENDED: '已停用',
  DENIED: '已驳回',
}

const VEHICLE_LABELS: Record<string, string> = {
  ON_FOOT: '步行',
  BICYCLE: '自行车',
  ELECTRIC: '电动车',
  CAR: '汽车',
}

function docLabels(types: DocType[]): string[] {
  return types.map((value) => DOC_TYPES.find((doc) => doc.value === value)?.label ?? value)
}

/** 万分比整数 → 百分比字符串（只做整数运算）。 */
function bpsText(bps: number): string {
  const safe = Math.abs(Math.trunc(bps))
  return `${Math.floor(safe / 100)}.${(safe % 100).toString().padStart(2, '0')}%`
}

const phase = ref<'loading' | 'error' | 'success'>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const profile = ref<RiderProfile | null>(null)
const eligibility = ref<RiderEligibility | null>(null)
const eligibilityError = ref('')

/** 平台当前条款版本：只信资格响应下发的 riderTermsVersion，缺位时禁用提交（不猜）。 */
const riderTermsVersion = computed(() => eligibility.value?.riderTermsVersion ?? '')

// 入驻表单
const docMediaIds = ref<Partial<Record<DocType, string>>>({})
const docPreviews = ref<Partial<Record<DocType, string>>>({})
const uploadingDocType = ref<DocType | ''>('')
const docError = ref('')
const acceptedTerms = ref(false)
const submitting = ref(false)
const serverErrorLines = ref<string[]>([])
const submitFeedback = ref('')
const submitOk = ref(false)

// 档案编辑
const serviceAreasText = ref('')
const vehicleType = ref<RiderProfileUpdateInput['vehicleType']>('ON_FOOT')
const online = ref(false)
const savingProfile = ref(false)
const profileFeedback = ref('')
const profileOk = ref(false)

function collectServerErrorLines(cause: unknown, fallback: string): string[] {
  const lines = [errorTextOf(cause, fallback)]
  if (cause instanceof V2ApiError) {
    for (const [key, value] of Object.entries(cause.details ?? {})) {
      if (typeof value === 'string' && value !== '') lines.push(`${key}: ${value}`)
      else if (Array.isArray(value)) {
        for (const item of value) {
          if (typeof item === 'string' && item !== '') lines.push(`${key}: ${item}`)
        }
      }
    }
  }
  return lines
}

async function load(): Promise<void> {
  phase.value = 'loading'
  errorText.value = ''
  eligibilityError.value = ''
  // 档案与资格两个读互相独立：档案 404 是正常未入驻态，资格查询失败单独如实提示
  const profileTask = getMyRiderProfile()
    .then((result) => {
      profile.value = result
      serviceAreasText.value = result.serviceAreas.join(',')
      vehicleType.value = result.vehicleType ?? 'ON_FOOT'
      online.value = result.online ?? false
    })
    .catch((cause) => {
      if (cause instanceof V2ApiError && cause.httpStatus === 404) {
        profile.value = null
        return
      }
      throw cause
    })
  const eligibilityTask = getMyRiderEligibility()
    .then((result) => {
      eligibility.value = result
    })
    .catch((cause) => {
      if (cause instanceof V2ApiError && cause.httpStatus === 404) {
        eligibility.value = null
        return
      }
      eligibilityError.value = errorTextOf(cause, '资格状态查询失败')
    })

  try {
    await Promise.all([profileTask, eligibilityTask])
    phase.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, '骑手信息加载失败')
    errorText.value = info.text
    errorKind.value = info.kind
    phase.value = 'error'
  }
}

// ---------- 材料上传 ----------

function pickDoc(type: DocType): void {
  if (uploadingDocType.value !== '') return
  Taro.chooseMedia({
    count: 1,
    mediaType: ['image'],
    sizeType: ['compressed'],
    success: (result) => {
      const filePath = result.tempFiles[0]?.tempFilePath
      if (filePath) void uploadDoc(type, filePath)
    },
    fail: () => {
      docError.value = '未选择图片'
    },
  })
}

async function uploadDoc(type: DocType, filePath: string): Promise<void> {
  uploadingDocType.value = type
  docError.value = ''
  try {
    const media = await uploadMediaFile({ filePath, purpose: 'VERIFICATION_PROOF' })
    docMediaIds.value = { ...docMediaIds.value, [type]: media.id }
    docPreviews.value = { ...docPreviews.value, [type]: filePath }
  } catch (cause) {
    docError.value = errorTextOf(cause, '材料上传失败，请重试')
  } finally {
    uploadingDocType.value = ''
  }
}

async function submitEligibility(): Promise<void> {
  if (submitting.value) return
  serverErrorLines.value = []
  submitFeedback.value = ''
  // 至少提交一份材料；服务端要求的必需材料以 eligibility.requiredDocuments 为准
  const required = eligibility.value?.requiredDocuments ?? []
  const documents: RiderEligibilitySubmitInput['documents'] = DOC_TYPES
    .filter((doc) => docMediaIds.value[doc.value])
    .map((doc) => ({ type: doc.value, mediaId: docMediaIds.value[doc.value] as string }))
  if (documents.length === 0) {
    serverErrorLines.value = ['请至少上传一份材料']
    return
  }
  const missingRequired = required.filter((type) => !docMediaIds.value[type])
  if (missingRequired.length > 0) {
    serverErrorLines.value = [`平台要求必需材料：${docLabels(missingRequired).join('、')}`]
    return
  }
  // acceptedTermsVersion 必须等于服务端下发的 riderTermsVersion：没有下发就不猜、不提交
  if (!riderTermsVersion.value) {
    serverErrorLines.value = ['服务端未下发条款版本，暂不能提交入驻申请']
    return
  }
  if (!acceptedTerms.value) {
    serverErrorLines.value = ['请先阅读并同意骑手服务协议']
    return
  }
  submitting.value = true
  try {
    eligibility.value = await submitMyRiderEligibility({ documents, acceptedTermsVersion: riderTermsVersion.value })
    submitOk.value = true
    submitFeedback.value = '入驻申请已提交，等待审核'
    // 材料被受理后档案/资格可能已变化，整页按服务端最新事实刷新
    await load()
  } catch (cause) {
    submitOk.value = false
    submitFeedback.value = ''
    serverErrorLines.value = collectServerErrorLines(cause, '入驻申请失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

// ---------- 档案编辑 ----------

async function saveProfile(): Promise<void> {
  if (savingProfile.value || !profile.value) return
  profileFeedback.value = ''
  const serviceAreas = serviceAreasText.value
    .split(/[,，、\s]+/)
    .map((area) => area.trim())
    .filter((area) => area !== '')
  if (serviceAreas.length === 0) {
    profileOk.value = false
    profileFeedback.value = '请至少填写一个服务区域'
    return
  }
  savingProfile.value = true
  try {
    profile.value = await updateMyRiderProfile({ serviceAreas, vehicleType: vehicleType.value, online: online.value })
    profileOk.value = true
    profileFeedback.value = '档案已更新'
  } catch (cause) {
    profileOk.value = false
    profileFeedback.value = errorTextOf(cause, '档案保存失败，请稍后重试')
  } finally {
    savingProfile.value = false
  }
}

defineExpose({
  phase,
  errorText,
  profile,
  eligibility,
  eligibilityError,
  docMediaIds,
  docPreviews,
  uploadingDocType,
  docError,
  acceptedTerms,
  submitting,
  serverErrorLines,
  submitFeedback,
  submitOk,
  serviceAreasText,
  vehicleType,
  online,
  savingProfile,
  profileFeedback,
  profileOk,
  riderTermsVersion,
  bpsText,
  docLabels,
  load,
  pickDoc,
  uploadDoc,
  submitEligibility,
  saveProfile,
})

onMounted(() => {
  void load()
})
</script>

<style lang="scss">
.v2-rider {
  min-height: 100vh;
  background: var(--feige-bg);
  padding: 28rpx;
  padding-bottom: calc(48rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;

  &__body { display: flex; flex-direction: column; gap: 22rpx; }
  &__card {
    background: transparent;
    border: 0;
    border-radius: 0;
    box-shadow: none;
    padding: 12rpx 0;
    display: flex; flex-direction: column; gap: 16rpx;
  }
  &__section { font-size: calc(31rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__state { font-size: calc(33rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }
  &__state--denied { color: var(--feige-danger); }
  &__meta { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55; }
  &__hint { font-size: calc(23rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.55; }
  &__input {
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-surface-muted);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__row { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__option {
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border); font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); background: var(--feige-surface);
    transition: color 120ms ease, background-color 120ms ease;
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  &__option-btn {
    height: 72rpx; line-height: 72rpx; padding: 0 30rpx; background: var(--feige-surface-muted); color: var(--feige-text-secondary);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &[disabled] { opacity: 0.45; }
  }
  &__doc { display: flex; flex-direction: column; gap: 8rpx; }
  &__primary {
    height: 88rpx; line-height: 88rpx; background: var(--feige-cta); color: var(--feige-accent-contrast);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(29rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__error { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-danger); }
  &__ok { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-success); }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
}
</style>
