<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <!-- 整页低代码宿主：rider-onboarding-lowcode 已发布 → 渲染整页；未发布/失败 → 原生兜底 -->
  <LowcodeShell page-key="rider-onboarding-lowcode">
  <view class="v2-rider">
    <LowcodeShell page-key="rider-onboarding-shell" />
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <feige-loading v-if="phase === 'loading'" />

    <feige-error-phase v-else-if="phase === 'error'" :text="errorText" :kind="errorKind" @retry="load" />

    <view v-else class="v2-rider__body">
      <!-- 资格状态卡：以服务端评估为准 -->
      <view class="v2-rider__card">
        <text class="v2-rider__section">{{ t('mini.riderOnboarding.sectionQualification') }}</text>
        <template v-if="eligibility">
          <text v-if="eligibility.deniedReason" class="v2-rider__state v2-rider__state--denied">{{ t('mini.riderOnboarding.deniedTitle') }}</text>
          <text v-else class="v2-rider__state">{{ eligibility.eligible ? t('mini.riderOnboarding.eligible') : t('mini.riderOnboarding.notEligible') }}</text>
          <text v-if="eligibility.deniedReason" class="v2-rider__meta">{{ t('mini.riderOnboarding.deniedReasonPrefix') }}{{ eligibility.deniedReason }}</text>
          <text v-if="eligibility.deniedReason" class="v2-rider__hint">{{ t('mini.riderOnboarding.deniedHint') }}</text>
          <text v-for="reason in eligibility.reasons ?? []" :key="reason" class="v2-rider__meta">{{ reason }}</text>
          <!-- denialCodes 为机器可读 ErrorCode，仅留审计/客服详情；C 端理由由 reasons[] 人话承载，不再直出蛇形码（LB-07）。 -->
          <text v-if="(eligibility.requiredDocuments ?? []).length > 0" class="v2-rider__meta">{{ t('mini.riderOnboarding.requiredDocsPrefix') }}{{ docLabels(eligibility.requiredDocuments ?? []).join('、') }}</text>
          <text v-if="(eligibility.submittedDocuments ?? []).length > 0" class="v2-rider__meta">{{ t('mini.riderOnboarding.submittedDocsPrefix') }}{{ docLabels(eligibility.submittedDocuments ?? []).join('、') }}</text>
          <text class="v2-rider__meta">{{ t('mini.riderOnboarding.evaluatedAtPrefix') }}{{ formatDateTime(eligibility.evaluatedAt) }}</text>
          <text v-if="eligibility.riderTermsVersion" class="v2-rider__meta">{{ t('mini.riderOnboarding.termsVersionPrefix') }}{{ eligibility.riderTermsVersion }}</text>
        </template>
        <text v-else class="v2-rider__meta">{{ eligibilityError || t('mini.riderOnboarding.noEvaluation') }}</text>
      </view>

      <!-- 已入驻（非驳回态）：档案 + 编辑；驳回态骑手隐藏档案卡、改走下方补件重提 -->
      <template v-if="profile && !eligibility?.deniedReason">
        <!-- 收益看板（P1）：完结订单结算口径，未结算单计 0；点进骑手收益页（明细/提现） -->
        <view class="v2-rider__card feige-press" @tap="goRiderEarnings">
          <text class="v2-rider__section">{{ t('mini.errandEarnings.title') }}</text>
          <view class="v2-rider__row">
            <text class="v2-rider__meta">{{ t('mini.errandEarnings.today', { count: earnings?.today.completedCount ?? 0, yuan: earningsYuan(earnings?.today.incomeMinor ?? 0) }) }}</text>
          </view>
          <view class="v2-rider__row">
            <text class="v2-rider__meta">{{ t('mini.errandEarnings.week', { count: earnings?.week.completedCount ?? 0, yuan: earningsYuan(earnings?.week.incomeMinor ?? 0) }) }}</text>
          </view>
          <view class="v2-rider__row">
            <text class="v2-rider__meta">{{ t('mini.errandEarnings.month', { count: earnings?.month.completedCount ?? 0, yuan: earningsYuan(earnings?.month.incomeMinor ?? 0) }) }}</text>
          </view>
        </view>

        <view class="v2-rider__card">
          <text class="v2-rider__section">{{ t('mini.tpl.my-rider-profile') }}</text>
          <text class="v2-rider__state">{{ riderStateLabel(profile.state) }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.service-areas') }}{{ profile.serviceAreas.join('、') || t('mini.common.notSet') }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.vehicle') }}{{ riderVehicleLabel(profile.vehicleType ?? '') || t('mini.common.notSet') }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.online-status') }}{{ profile.online ? t('mini.tpl.online') : t('mini.tpl.offline') }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.completed') }}{{ profile.completedCount ?? 0 }} {{ t('mini.tpl.orders') }}</text>
          <text v-if="profile.positiveRateBps !== undefined" class="v2-rider__meta">{{ t('mini.tpl.positive-rate') }}{{ bpsText(profile.positiveRateBps) }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.updated') }}{{ formatDateTime(profile.updatedAt) }}</text>
        </view>

        <view class="v2-rider__card">
          <text class="v2-rider__section">{{ t('mini.tpl.edit-profile') }}</text>
          <input v-model="serviceAreasText" placeholder-class="feige-ph" cursor-spacing="20" class="v2-rider__input" :placeholder="t('mini.tpl.service-areas-comma-separated-e-g-east-west')" />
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
            <text>{{ online ? '☑' : '☐' }} {{ t('mini.tpl.accept-orders') }}</text>
          </view>
          <!-- P2-27：这个开关现在真的决定能不能接单（此前只写不读，t('mini.tpl.offline')是装饰性标签）。
               端上把行为语义说清楚，与 JooqRiderEligibility 的 RIDER_OFFLINE 判定同口径。 -->
          <text class="v2-rider__meta">{{ online ? t('mini.tpl.online-you-appear-on-the-order-board-and-can-acc') : t('mini.tpl.offline-you-will-not-appear-on-the-board-or-acce') }}</text>
          <button class="v2-rider__primary" :disabled="savingProfile" @tap="saveProfile">
            {{ savingProfile ? t('mini.common.saving') : t('mini.tpl.save-profile') }}
          </button>
          <text v-if="profileFeedback" :class="profileOk ? 'v2-rider__ok' : 'v2-rider__error'">{{ profileFeedback }}</text>
        </view>
      </template>

      <!-- 未入驻（或档案为 NONE）或被驳回：提交 / 重新提交入驻材料 -->
      <view v-else class="v2-rider__card">
        <text class="v2-rider__section">{{ t('mini.tpl.onboarding-documents') }}</text>
        <text v-if="eligibility?.deniedReason" class="v2-rider__hint">{{ t('mini.tpl.resubmitted-after-rejection-fix-the-materials-ac') }}</text>
        <text class="v2-rider__hint">{{ t('mini.tpl.qualification-photos-are-uploaded-via-media-purp') }}</text>
        <view v-for="doc in DOC_TYPES" :key="doc.value" class="v2-rider__doc">
          <text class="v2-rider__meta">
            {{ doc.label }}{{ (eligibility?.requiredDocuments ?? []).includes(doc.value) ? t('mini.tpl.required') : t('mini.tpl.optional') }}
            {{ docMediaIds[doc.value] ? t('mini.tpl.uploaded-2') : '' }}
          </text>
          <button
            class="v2-rider__option-btn"
            :disabled="uploadingDocType !== ''"
            @tap="pickDoc(doc.value)"
          >{{ uploadingDocType === doc.value ? t('mini.common.uploading') : docMediaIds[doc.value] ? t('mini.tpl.re-upload') : t('mini.tpl.upload-photo') }}</button>
          <!-- 上传成功即渲染本地临时路径缩略图：docPreviews 只在上传成功后写入，失败不展示 -->
          <FeigeImage
            v-if="docPreviews[doc.value]"
            class="v2-rider__doc-preview"
            :src="docPreviews[doc.value]"
            mode="aspectFill"
          />
        </view>
        <text v-if="docError" class="v2-rider__error">{{ docError }}</text>

        <!-- 规则培训：服务端版本化题库核分；本地 storage 只缓存已通过提示 -->
        <view class="v2-rider__training">
          <text class="v2-rider__meta">
            {{ trainingPassed ? t('mini.tpl.rules-training-exam-passed-80-to-pass') : t('mini.tpl.rules-training-exam-complete-and-pass-before-sub') }}
          </text>
          <button class="v2-rider__option-btn" :disabled="trainingExamLoading || !trainingExamMatchesLocal" @tap="openTraining">
            {{ trainingPassed ? t('mini.tpl.view-training-retake-exam') : t('mini.tpl.start-training-exam') }}
          </button>
        </view>
        <text v-if="trainingExamError" class="v2-rider__error">{{ trainingExamError }}</text>
        <view class="v2-rider__row feige-press" @tap="acceptedTerms = !acceptedTerms">
          <text>{{ acceptedTerms ? '☑' : '☐' }} {{ t('mini.tpl.i-have-read-and-agree') }}</text>
          <text class="v2-rider__link" @tap.stop="openTermsModal">{{ t('mini.tpl.rider-service-agreement') }}</text>
          <text>（{{ riderTermsVersion || t('mini.tpl.terms-version-not-provided') }}）</text>
        </view>
        <text v-if="!riderTermsVersion" class="v2-rider__error">{{ t('mini.tpl.terms-version-is-unavailable-the-rider-applicati') }}</text>
        <button class="v2-rider__primary" :disabled="submitting || !riderTermsVersion" @tap="submitEligibility">
          {{ submitting ? t('mini.common.submitting') : (eligibility?.deniedReason ? t('mini.tpl.resubmit-rider-application') : t('mini.tpl.submit-rider-application')) }}
        </button>
        <text v-if="submitFeedback" :class="submitOk ? 'v2-rider__ok' : 'v2-rider__error'">{{ submitFeedback }}</text>
        <view v-for="line in serverErrorLines" :key="line">
          <text class="v2-rider__error">{{ line }}</text>
        </view>
      </view>
    </view>

    <!-- ══════ 骑手服务协议正文弹层（V109：优先拉 RIDER_AGREEMENT，失败降级静态6条） ══════ -->
    <view v-if="termsModalVisible" class="v2-rider__mask">
      <view class="v2-rider__sheet">
        <view class="v2-rider__sheet-head">
          <text class="v2-rider__section">{{ t('mini.tpl.rider-service-agreement-2') }}</text>
          <text v-if="riderTermsVersion" class="v2-rider__meta">{{ t('mini.tpl.current-version') }}{{ riderTermsVersion }}</text>
        </view>
        <scroll-view scroll-y class="v2-rider__sheet-body">
          <!-- V109 已发布协议：rich-text 渲染 HTML（微信自动过滤脚本） -->
          <rich-text v-if="serverAgreementHtml" class="v2-rider__terms-rich" :nodes="serverAgreementHtml" />
          <!-- 降级：接口失败/未发布时展示原有静态6条 -->
          <template v-else>
            <view v-for="section in TERMS_SECTIONS" :key="section.title" class="v2-rider__terms-block">
              <text class="v2-rider__terms-title">{{ section.title }}</text>
              <text v-for="(p, pi) in section.paragraphs" :key="pi" class="v2-rider__terms-p">{{ p }}</text>
            </view>
          </template>
        </scroll-view>
        <button class="v2-rider__primary" @tap="agreeTerms">{{ t('mini.tpl.i-have-read-and-agree') }}</button>
      </view>
    </view>

    <!-- ══════ 规则培训考试弹层：读本 → 考试 → 结果 ══════ -->
    <view v-if="trainingView !== 'none'" class="v2-rider__mask">
      <view class="v2-rider__sheet">
        <!-- 培训读本 -->
        <template v-if="trainingView === 'reading'">
          <view class="v2-rider__sheet-head">
            <text class="v2-rider__section">{{ t('mini.tpl.rider-rules-training') }}</text>
            <text class="v2-rider__meta">{{ t('mini.tpl.about-3-minutes-to-read-then-take-the-exam') }}{{ EXAM_QUESTIONS.length }} {{ t('mini.tpl.multiple-choice-questions') }}{{ examPassScore }} {{ t('mini.tpl.points-to-pass') }}</text>
          </view>
          <scroll-view scroll-y class="v2-rider__sheet-body">
            <view v-for="section in TRAINING_SECTIONS" :key="section.title" class="v2-rider__terms-block">
              <text class="v2-rider__terms-title">{{ section.title }}</text>
              <text v-for="(p, pi) in section.paragraphs" :key="pi" class="v2-rider__terms-p">{{ p }}</text>
            </view>
          </scroll-view>
          <button class="v2-rider__primary" :disabled="!trainingExamMatchesLocal" @tap="startExam">{{ t('mini.tpl.i-have-read-it-start-the-exam') }}</button>
        </template>

        <!-- 考试答题 -->
        <template v-else-if="trainingView === 'exam'">
          <view class="v2-rider__sheet-head">
            <text class="v2-rider__section">{{ t('mini.tpl.rules-exam-total') }} {{ EXAM_QUESTIONS.length }} {{ t('mini.tpl.questions') }} {{ 100 / EXAM_QUESTIONS.length }} {{ t('mini.tpl.points-each') }}</text>
            <text class="v2-rider__meta">{{ t('mini.tpl.answered') }} {{ answeredCount }}/{{ EXAM_QUESTIONS.length }}{{ t('mini.tpl.submit-after-answering-all') }}</text>
          </view>
          <scroll-view scroll-y class="v2-rider__sheet-body">
            <view v-for="(q, qi) in EXAM_QUESTIONS" :key="qi" class="v2-rider__q">
              <text class="v2-rider__q-title">{{ qi + 1 }}.（{{ q.category }}）{{ q.question }}</text>
              <view
                v-for="(opt, oi) in q.options"
                :key="oi"
                class="v2-rider__opt feige-press"
                :class="{ 'v2-rider__opt--active': examAnswers[qi] === oi }"
                @tap="selectAnswer(qi, oi)"
              >{{ optionLabel(oi) }}. {{ opt }}</view>
            </view>
          </scroll-view>
          <button class="v2-rider__primary" :disabled="answeredCount < EXAM_QUESTIONS.length || examSubmitting" @tap="submitExam">
            {{ examSubmitting ? t('mini.common.submitting') : t('mini.tpl.submit-answers') }}
          </button>
        </template>

        <!-- 考试结果 -->
        <template v-else>
          <view class="v2-rider__sheet-head">
            <text class="v2-rider__section">{{ t('mini.tpl.exam-result') }}</text>
          </view>
          <view class="v2-rider__result">
            <text :class="examPassed && !examError ? 'v2-rider__state' : 'v2-rider__state--denied'">
              {{ examError ? t('mini.tpl.failed-to-submit-score-retry') : (examPassed ? t('mini.tpl.congratulations-you-passed-the-training-exam') : t('mini.tpl.not-passed-do-not-worry-you-can-retake-it')) }}
            </text>
            <text class="v2-rider__meta">{{ t('mini.tpl.score') }}{{ examScore }} {{ t('mini.tpl.points-correct') }} {{ examCorrectCount }}/{{ EXAM_QUESTIONS.length }}{{ t('mini.tpl.pass-mark') }} {{ examPassScore }} {{ t('mini.tpl.points-each') }}</text>
            <text v-if="examError" class="v2-rider__error">{{ examError }}</text>
          </view>
          <button v-if="examError && trainingExamMatchesLocal" class="v2-rider__primary" :disabled="examSubmitting" @tap="submitExam">
            {{ examSubmitting ? t('mini.common.submitting') : t('mini.tpl.resubmit-score') }}
          </button>
          <button v-if="!examPassed && !examError" class="v2-rider__primary" @tap="startExam">{{ t('mini.tpl.retake-exam') }}</button>
          <button class="v2-rider__primary" @tap="closeTraining">{{ examPassed ? t('mini.tpl.done-back-to-application') : t('mini.tpl.close') }}</button>
        </template>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
  </LowcodeShell>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'

/**
 * V2 平行实现：骑手入驻/档案（/api/v2/errand/riders/me[/eligibility]）。
 * 契约约束：
 *  - GET me 404 = 未入驻 → 展示材料表单；档案 state=NONE 同样允许（重新）提交材料；
 *  - RiderEligibilitySubmitRequest = documents[{type, mediaId}] + acceptedTermsVersion；
 *    材料必须真实上传（/media 三步直传，purpose=VERIFICATION_PROOF），不接受手填 mediaId；
 *  - acceptedTermsVersion 必须等于资格响应下发的 riderTermsVersion（不一致服务端 400）：
 *    客户端不猜版本号，响应没有该字段时禁用提交并如实提示，而不是编一个常量；
 *  - 已入驻走 RiderProfileUpdateRequest（serviceAreas/vehicleType/online）编辑档案；
 *  - 培训考试（V91）：本地出题本地判分，但**通过事实必须回传服务端记账**
 *    （POST /me/training-pass，80 分及以上服务端才写 training_passed_at）：
 *    该列才是 submitMyRiderEligibility 的后端前置，本地 storage 只是体验缓存，
 *    所以服务端记账成功后才置通过标记——记不上就如实报错，绝不静默标绿。
 */
import { computed, onMounted, ref } from 'vue'
import LowcodeShell from '../../lowcode/render/LowcodeShell.vue'
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { getMyRiderEligibility, getMyRiderProfile, getMyRiderEarnings, getMyRiderTrainingExam, submitMyRiderEligibility, submitMyRiderTrainingExam, updateMyRiderProfile } from '../../services/api/trade'
import { getPublicAgreement } from '../../services/api/campus'
import type { RiderEligibility, RiderProfile, ErrandRiderEarningsView } from '../../services/api/trade'
import type { components } from '@api-schema'
import { errorTextOf, formatDateTime, describePageError, formatYuanMinor, type PageErrorKind } from '../../pages/shared/page-utils'
import { RIDER_STATE_KEYS, RIDER_VEHICLE_KEYS, RIDER_DOCUMENT_KEYS, riderLabelOf } from '../../shared/rider-onboarding'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeImage from '../../pages/shared/FeigeImage.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.lcTxt.rider-onboarding-page-title')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type RiderEligibilitySubmitInput = components['schemas']['RiderEligibilitySubmitRequest']
type RiderProfileUpdateInput = components['schemas']['RiderProfileUpdateRequest']
type DocType = RiderEligibilitySubmitInput['documents'][number]['type']

const riderStateLabel = (code: string): string => riderLabelOf(RIDER_STATE_KEYS, code, t) || code
const riderVehicleLabel = (code: string): string => riderLabelOf(RIDER_VEHICLE_KEYS, code, t)
const riderDocumentLabel = (code: string): string => riderLabelOf(RIDER_DOCUMENT_KEYS, code, t)

const DOC_TYPES = [
  { value: 'STUDENT_CARD', get label() { return riderDocumentLabel('STUDENT_CARD') } },
  { value: 'ID_CARD', get label() { return riderDocumentLabel('ID_CARD') } },
  { value: 'HEALTH_CODE', get label() { return riderDocumentLabel('HEALTH_CODE') } },
  { value: 'VEHICLE_LICENSE', get label() { return riderDocumentLabel('VEHICLE_LICENSE') } },
] as const

const VEHICLE_OPTIONS = [
  { value: 'ON_FOOT', get label() { return riderVehicleLabel('ON_FOOT') } },
  { value: 'BICYCLE', get label() { return riderVehicleLabel('BICYCLE') } },
  { value: 'ELECTRIC', get label() { return riderVehicleLabel('ELECTRIC') } },
  { value: 'CAR', get label() { return riderVehicleLabel('CAR') } },
] as const

/**
 * 骑手服务协议正文：纯前端静态文案，仅用于入驻前展示与勾选确认。
 * 服务条款版本号仍以服务端 riderTermsVersion 为准（提交时原样回传），此处不替代契约字段。
 */
const TERMS_SECTIONS: { title: string; paragraphs: string[] }[] = [
  {
    get title() { return t('mini.enums.data.article-1-service-scope-and-cooperation') },
    paragraphs: [
      t('mini.tpl.1-1-feige-campus-the-platform-matches-campus-use'),
      t('mini.tpl.1-2-riders-are-independent-partners-no-employmen'),
      t('mini.tpl.1-3-riders-must-complete-real-name-verification-'),
    ],
  },
  {
    get title() { return t('mini.enums.data.article-2-rider-rights-and-duties') },
    paragraphs: [
      t('mini.tpl.2-1-riders-are-entitled-to-delivery-pay-under-th'),
      t('mini.tpl.2-2-riders-must-deliver-within-the-estimated-tim'),
      t('mini.tpl.2-3-riders-must-handle-items-carefully-keep-pack'),
      t('mini.tpl.2-4-riders-must-serve-politely-obey-traffic-rule'),
    ],
  },
  {
    get title() { return t('mini.enums.data.article-3-fees-settlement-and-withdrawal') },
    paragraphs: [
      t('mini.tpl.3-1-after-completion-and-confirmed-delivery-the-'),
      t('mini.tpl.3-2-riders-can-withdraw-from-the-balance-page-fe'),
      t('mini.tpl.3-3-deductions-from-cancellations-complaints-or-'),
    ],
  },
  {
    get title() { return t('mini.enums.data.article-4-privacy-and-data-protection') },
    paragraphs: [
      t('mini.tpl.4-1-riders-must-not-disclose-user-names-phones-d'),
      t('mini.tpl.4-2-riders-must-not-add-users-privately-or-accep'),
      t('mini.tpl.4-3-after-delivery-user-information-must-not-be-'),
    ],
  },
  {
    get title() { return t('mini.enums.data.article-5-liability-for-breach') },
    paragraphs: [
      t('mini.tpl.5-1-late-delivery-unjustified-cancellation-or-at'),
      t('mini.tpl.5-2-reaching-the-threshold-suspends-order-access'),
      t('mini.tpl.5-3-riders-are-liable-for-damage-loss-or-privacy'),
    ],
  },
  {
    get title() { return t('mini.enums.data.article-6-miscellaneous') },
    paragraphs: [
      t('mini.tpl.6-1-the-platform-may-update-this-agreement-rider'),
      t('mini.tpl.6-2-this-agreement-takes-effect-when-the-rider-a'),
    ],
  },
]

/** 培训读本：配送规范 / 食品安全 / 用户沟通 / 异常处理，约 3 分钟读完。 */
const TRAINING_SECTIONS: { title: string; paragraphs: string[] }[] = [
  {
    get title() { return t('mini.enums.data.1-delivery-rules') },
    paragraphs: [
      t('mini.tpl.on-time-delivery-deliver-within-the-estimate-and'),
      t('mini.tpl.verify-orders-check-merchant-items-and-quantitie'),
      t('mini.tpl.intact-packaging-handle-carefully-keep-soups-and'),
    ],
  },
  {
    get title() { return t('mini.enums.data.2-food-safety') },
    paragraphs: [
      t('mini.tpl.keep-food-sealed-in-transit-never-open-or-taste-'),
      t('mini.tpl.a-valid-health-certificate-is-required-keep-hand'),
      t('mini.tpl.never-mix-food-with-cleaners-odorous-or-contamin'),
      t('mini.tpl.if-food-spills-spoils-or-packaging-is-damaged-ph'),
    ],
  },
  {
    get title() { return t('mini.enums.data.3-user-communication') },
    paragraphs: [
      t('mini.tpl.use-polite-language-and-introduce-yourself-as-a-'),
      t('mini.tpl.tell-users-your-real-location-and-eta-honestly'),
      t('mini.tpl.stay-calm-in-disputes-resolve-via-platform-suppo'),
    ],
  },
  {
    get title() { return t('mini.enums.data.4-exception-handling') },
    paragraphs: [
      t('mini.tpl.slow-merchant-confirm-the-new-time-inform-the-us'),
      t('mini.tpl.user-unavailable-call-or-message-follow-platform'),
      t('mini.tpl.damaged-or-lost-item-keep-photo-evidence-report-'),
      t('mini.tpl.possible-delay-from-traffic-or-weather-notify-th'),
    ],
  },
]

/** 考试题库：配送规范 6 题、食品安全 5 题、用户沟通 4 题、异常处理 5 题，共 20 题。 */
const EXAM_QUESTIONS: { category: string; question: string; options: string[] }[] = [
  { category: t('mini.common.deliveryNorm'), question: t('mini.tpl.what-should-a-rider-do-first-at-pickup'), options: [t('mini.tpl.just-take-the-nearest-food'), t('mini.tpl.verify-merchant-items-and-quantity-match-the-ord'), t('mini.tpl.post-a-photo-to-moments-first'), t('mini.tpl.hurry-the-merchant')] },
  { category: t('mini.common.deliveryNorm'), question: t('mini.tpl.what-is-the-correct-way-to-handle-packaging-in-t'), options: [t('mini.tpl.stack-and-squeeze-freely'), t('mini.tpl.handle-gently-and-keep-soups-upright'), t('mini.tpl.open-and-check'), t('mini.tpl.let-it-bounce-on-the-back')] },
  { category: t('mini.common.deliveryNorm'), question: t('mini.tpl.within-what-time-should-the-rider-deliver'), options: [t('mini.tpl.deliver-whenever'), t('mini.tpl.deliver-on-time-within-the-estimate'), t('mini.tpl.at-least-two-hours-late'), t('mini.tpl.next-day')] },
  { category: t('mini.common.deliveryNorm'), question: t('mini.tpl.what-is-correct-after-delivery'), options: [t('mini.tpl.leave-without-a-word'), t('mini.tpl.hand-over-politely-and-ask-the-user-to-confirm'), t('mini.tpl.let-the-user-find-it'), t('mini.tpl.post-photos-in-a-group-chat')] },
  { category: t('mini.common.deliveryNorm'), question: t('mini.tpl.which-traffic-safety-practice-is-correct'), options: [t('mini.tpl.run-red-lights-to-save-time'), t('mini.tpl.ride-against-traffic-for-speed'), t('mini.tpl.obey-traffic-rules-and-stay-safe'), t('mini.tpl.use-the-phone-while-riding')] },
  { category: t('mini.common.deliveryNorm'), question: t('mini.tpl.cannot-reach-the-user-at-dropoff-what-to-do'), options: [t('mini.tpl.throw-the-food-away'), t('mini.tpl.call-or-leave-a-message-then-wait-or-report-per-'), t('mini.tpl.eat-it'), t('mini.tpl.ignore-it')] },
  { category: t('mini.common.foodSafety'), question: t('mini.tpl.may-a-rider-open-the-food-container-in-transit'), options: [t('mini.tpl.eat-if-hungry'), t('mini.tpl.take-a-secret-taste'), t('mini.tpl.no-keep-it-sealed-throughout'), t('mini.tpl.open-if-packaging-is-loose')] },
  { category: t('mini.common.foodSafety'), question: t('mini.tpl.which-health-requirement-is-correct'), options: [t('mini.tpl.no-certificate-needed'), t('mini.tpl.hold-a-valid-health-certificate-and-keep-hands-c'), t('mini.tpl.deliver-while-sick'), t('mini.tpl.a-mask-is-enough')] },
  { category: t('mini.common.foodSafety'), question: t('mini.tpl.which-items-may-be-packed-with-food'), options: [t('mini.tpl.cleaners'), t('mini.tpl.odorous-items'), t('mini.tpl.sealed-food-of-the-same-kind'), t('mini.tpl.freshly-sprayed-insecticide')] },
  { category: t('mini.common.foodSafety'), question: t('mini.tpl.food-spilled-in-transit-what-should-the-rider-do'), options: [t('mini.tpl.repackage-and-continue'), t('mini.tpl.eat-the-damaged-part'), t('mini.tpl.photograph-and-report-to-merchant-and-platform'), t('mini.tpl.deliver-silently')] },
  { category: t('mini.common.foodSafety'), question: t('mini.tpl.food-is-visibly-spoiled-in-transit-what-to-do'), options: [t('mini.tpl.deliver-anyway'), t('mini.tpl.report-immediately-stop-delivery-and-do-not-hand'), t('mini.tpl.just-dump-it'), t('mini.tpl.cover-it-with-seasoning')] },
  { category: t('mini.common.userComm'), question: t('mini.tpl.what-is-the-correct-phone-opening'), options: [t('mini.tpl.hey-is-your-food-here'), t('mini.tpl.hello-i-am-your-feige-campus-rider-your-order-ha'), t('mini.tpl.hey-come-down'), t('mini.tpl.who-is-the-order-contact')] },
  { category: t('mini.common.userComm'), question: t('mini.tpl.how-should-a-rider-answer-progress-questions'), options: [t('mini.tpl.hang-up-impatiently'), t('mini.tpl.truthfully-give-location-and-eta'), t('mini.tpl.lie-about-arriving-soon'), t('mini.tpl.do-not-reply')] },
  { category: t('mini.common.userComm'), question: t('mini.tpl.what-is-correct-when-a-dispute-occurs'), options: [t('mini.tpl.argue-with-the-user'), t('mini.tpl.threaten-the-user'), t('mini.tpl.stay-calm-and-resolve-via-platform-support'), t('mini.common.blacklistUser')] },
  { category: t('mini.common.userComm'), question: t('mini.tpl.may-a-rider-privately-add-the-user-s-wechat-or-p'), options: [t('mini.tpl.yes-for-next-time'), t('mini.tpl.yes-if-the-user-agrees'), t('mini.tpl.no-it-violates-the-rules'), t('mini.tpl.sometimes')] },
  { category: t('mini.common.abnormalHandling'), question: t('mini.tpl.merchant-is-much-slower-than-estimated-what-shou'), options: [t('mini.tpl.cancel-the-order'), t('mini.tpl.hurry-and-confirm-the-time-with-the-merchant-the'), t('mini.tpl.wait-by-the-door-on-the-phone'), t('mini.tpl.take-someone-else-s-order')] },
  { category: t('mini.common.abnormalHandling'), question: t('mini.tpl.user-not-in-the-dorm-at-arrival-what-to-do'), options: [t('mini.tpl.leave-it-in-a-corridor-corner'), t('mini.tpl.call-or-message-then-place-or-wait-per-platform-'), t('mini.tpl.take-and-eat-it'), t('mini.tpl.throw-it-in-the-bin')] },
  { category: t('mini.common.abnormalHandling'), question: t('mini.tpl.item-damaged-in-transit-what-should-the-rider-do'), options: [t('mini.tpl.hide-it'), t('mini.tpl.privately-pay-the-user'), t('mini.tpl.photograph-evidence-report-to-the-platform-and-l'), t('mini.tpl.discard-and-rebuy')] },
  { category: t('mini.common.abnormalHandling'), question: t('mini.tpl.traffic-may-cause-delay-what-should-the-rider-do'), options: [t('mini.tpl.notify-no-one'), t('mini.tpl.notify-the-user-and-platform-immediately'), t('mini.tpl.speed-against-traffic'), t('mini.common.cancelOrder')] },
  { category: t('mini.common.abnormalHandling'), question: t('mini.tpl.wrong-order-picked-up-what-to-do'), options: [t('mini.tpl.deliver-the-wrong-one'), t('mini.tpl.stop-immediately-and-contact-the-merchant-or-pla'), t('mini.tpl.throw-the-food-away-2'), t('mini.tpl.take-it-home')] },
]

/** 本地化题面必须与服务端题目 ID 顺序相符；正确选项键不进入小程序包。 */
const LOCAL_EXAM_VERSION = 'rider-training-2026-11-v1'
const LOCAL_EXAM_QUESTION_IDS = Array.from({ length: 20 }, (_, index) =>
  `${LOCAL_EXAM_VERSION}-q${String(index + 1).padStart(2, '0')}`)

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

// ---------- 协议正文弹层（纯前端静态展示） ----------
const termsModalVisible = ref(false)

// ---------- 规则培训考试（本地化题面、服务端版本与判分） ----------
const TRAINING_PASS_KEY = 'v2_rider_training_passed'
const trainingPassed = ref(false)
const trainingView = ref<'none' | 'reading' | 'exam' | 'result'>('none')
const trainingExam = ref<import('../../services/api/trade').RiderTrainingExamCatalog | null>(null)
const trainingExamLoading = ref(true)
const trainingExamError = ref('')
const trainingExamMatchesLocal = computed(() =>
  trainingExam.value !== null
  && trainingExam.value.examVersion === LOCAL_EXAM_VERSION
  && trainingExam.value.questionIds.length === LOCAL_EXAM_QUESTION_IDS.length
  && trainingExam.value.questionIds.every((questionId, index) => questionId === LOCAL_EXAM_QUESTION_IDS[index]))
const examPassScore = computed(() => trainingExam.value?.passScore ?? 80)
/** 题号 -> 选中选项下标 */
const examAnswers = ref<Record<number, number>>({})
const examScore = ref(0)
const examCorrectCount = ref(0)
const examPassed = ref(false)
/** 成绩提交中（POST /me/training-pass 在途）：按钮防连点 */
const examSubmitting = ref(false)
/** 成绩提交失败原因（服务端拒绝/网络失败）：未记上就不置通过标记，如实展示而非静默标绿 */
const examError = ref('')
const answeredCount = computed(() => Object.keys(examAnswers.value).length)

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
      eligibilityError.value = errorTextOf(cause, t('mini.tpl.failed-to-check-qualification-status'))
    })
  const trainingExamTask = getMyRiderTrainingExam()
    .then((catalog) => {
      trainingExam.value = catalog
      trainingExamError.value = trainingExamMatchesLocal.value
        ? ''
        : t('mini.tpl.training-exam-version-updated-reopen-the-page')
      // 服务端通过事实包含旧 training_passed_at 记录，恢复新设备/清缓存后的兼容状态。
      // 本地 storage 只做离线提示，不能覆盖服务端返回的资格事实。
      trainingPassed.value = catalog.passed
      try {
        if (catalog.passed) Taro.setStorageSync(TRAINING_PASS_KEY, '1')
        else Taro.removeStorageSync(TRAINING_PASS_KEY)
      } catch { /* 缓存不可用不改变服务端资格事实 */ }
    })
    .catch((cause) => {
      trainingExam.value = null
      trainingExamError.value = errorTextOf(cause, t('mini.tpl.failed-to-load-rider-info'))
    })
    .finally(() => {
      trainingExamLoading.value = false
    })

  try {
    await Promise.all([profileTask, eligibilityTask, trainingExamTask])
    phase.value = 'success'
  } catch (cause) {
    const info = describePageError(cause, t('mini.tpl.failed-to-load-rider-info'))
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
      docError.value = t('mini.common.noImageSelected')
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
    docError.value = errorTextOf(cause, t('mini.tpl.failed-to-upload-materials-retry'))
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
    serverErrorLines.value = [t('mini.tpl.upload-at-least-one-document')]
    return
  }
  const missingRequired = required.filter((type) => !docMediaIds.value[type])
  if (missingRequired.length > 0) {
    serverErrorLines.value = [t('mini.tpl.required-documents-p1', { p1: (docLabels(missingRequired).join('、')) })]
    return
  }
  // acceptedTermsVersion 必须等于服务端下发的 riderTermsVersion：没有下发就不猜、不提交
  if (!riderTermsVersion.value) {
    serverErrorLines.value = [t('mini.tpl.terms-version-is-unavailable-the-rider-applicati')]
    return
  }
  if (!acceptedTerms.value) {
    serverErrorLines.value = [t('mini.tpl.read-and-accept-the-rider-service-agreement-firs')]
    return
  }
  // 客户端按服务端返回的通过事实改善体验；最终门禁仍由 training_passed_at 服务端校验。
  if (!trainingPassed.value) {
    serverErrorLines.value = [t('mini.tpl.complete-rider-training-and-pass-the-exam-first-', { p1: examPassScore.value })]
    return
  }
  submitting.value = true
  try {
    eligibility.value = await submitMyRiderEligibility({ documents, acceptedTermsVersion: riderTermsVersion.value })
    submitOk.value = true
    submitFeedback.value = t('mini.tpl.application-submitted-awaiting-review')
    // 材料被受理后档案/资格可能已变化，整页按服务端最新事实刷新
    await load()
  } catch (cause) {
    submitOk.value = false
    submitFeedback.value = ''
    serverErrorLines.value = collectServerErrorLines(cause, t('mini.tpl.application-failed-try-again-later'))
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
    profileFeedback.value = t('mini.tpl.enter-at-least-one-service-area')
    return
  }
  savingProfile.value = true
  try {
    profile.value = await updateMyRiderProfile({ serviceAreas, vehicleType: vehicleType.value, online: online.value })
    profileOk.value = true
    profileFeedback.value = t('mini.tpl.profile-updated')
  } catch (cause) {
    profileOk.value = false
    profileFeedback.value = errorTextOf(cause, t('mini.tpl.failed-to-save-profile-try-again-later'))
  } finally {
    savingProfile.value = false
  }
}

// ---------- 协议正文弹层 ----------

/**
 * V109：优先从 RIDER_AGREEMENT 拉取已发布富文本；404/网络失败时留空，
 * 模板自动降级展示原有静态 6 条（TERMS_SECTIONS）。
 * 拉取在打开弹层时触发一次并缓存（组件存活期内不重复请求）。
 */
const serverAgreementHtml = ref('')
let serverAgreementTried = false

async function loadServerAgreement(): Promise<void> {
  if (serverAgreementTried) return
  serverAgreementTried = true
  try {
    const doc = await getPublicAgreement('RIDER_AGREEMENT')
    serverAgreementHtml.value = doc.content ?? ''
  } catch {
    // 失败/未发布：保持空串，模板降级到静态 6 条
    serverAgreementHtml.value = ''
  }
}

function openTermsModal(): void {
  termsModalVisible.value = true
  void loadServerAgreement()
}

/** 弹层底部按钮关闭：同时视为已阅读，自动勾选协议（不能点遮罩绕过）。 */
function agreeTerms(): void {
  termsModalVisible.value = false
  acceptedTerms.value = true
}

// ---------- 规则培训考试 ----------

function optionLabel(oi: number): string {
  return String.fromCharCode(65 + oi)
}

/** 页面加载时恢复本地通过标记；存储不可用按未通过处理（fail-close，不静默放行）。 */
function loadTrainingPassed(): void {
  try {
    trainingPassed.value = Taro.getStorageSync(TRAINING_PASS_KEY) === '1'
  } catch {
    trainingPassed.value = false
  }
}
function openTraining(): void {
  if (trainingExamLoading.value || !trainingExamMatchesLocal.value) return
  examAnswers.value = {}
  trainingView.value = 'reading'
}

function startExam(): void {
  if (trainingExamLoading.value || !trainingExamMatchesLocal.value) return
  examAnswers.value = {}
  examScore.value = 0
  examCorrectCount.value = 0
  examPassed.value = false
  examError.value = ''
  trainingView.value = 'exam'
}

function selectAnswer(qi: number, oi: number): void {
  examAnswers.value = { ...examAnswers.value, [qi]: oi }
}

async function submitExam(): Promise<void> {
  if (examSubmitting.value) return
  examError.value = ''
  const catalog = trainingExam.value
  if (!catalog || !trainingExamMatchesLocal.value) {
    examError.value = t('mini.tpl.training-exam-version-updated-reopen-the-page')
    trainingView.value = 'result'
    return
  }
  if (EXAM_QUESTIONS.some((_, index) => !Number.isInteger(examAnswers.value[index])
      || examAnswers.value[index] < 0 || examAnswers.value[index] > 3)) {
    examError.value = t('mini.tpl.submit-after-answering-all')
    return
  }

  const answers = catalog.questionIds.map((questionId, index) => ({
    questionId,
    selectedOption: examAnswers.value[index],
  }))
  examSubmitting.value = true
  try {
    const result = await submitMyRiderTrainingExam({ examVersion: catalog.examVersion, answers })
    if (result.examVersion !== catalog.examVersion
        || !Number.isInteger(result.score) || result.score < 0 || result.score > 100
        || !Number.isInteger(result.correctCount) || result.correctCount < 0 || result.correctCount > EXAM_QUESTIONS.length
        || result.passed !== (result.score >= catalog.passScore)) {
      throw new Error('exam result does not match current exam version')
    }
    examScore.value = result.score
    examCorrectCount.value = result.correctCount
    examPassed.value = result.passed
    if (result.passed) {
      trainingPassed.value = true
      try { Taro.setStorageSync(TRAINING_PASS_KEY, '1') } catch { /* 缓存不可用不阻断服务端通过事实 */ }
    }
  } catch (cause) {
    if (cause instanceof V2ApiError && cause.httpStatus === 409) {
      trainingExam.value = null
      trainingExamError.value = t('mini.tpl.training-exam-version-updated-reopen-the-page')
      examError.value = trainingExamError.value
    } else {
      examError.value = errorTextOf(cause, t('mini.tpl.failed-to-submit-score-retry'))
    }
  } finally {
    examSubmitting.value = false
  }
  trainingView.value = 'result'
}

function closeTraining(): void {
  trainingView.value = 'none'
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
  termsModalVisible,
  trainingPassed,
  trainingView,
  examAnswers,
  examScore,
  examPassed,
  examSubmitting,
  examError,
  answeredCount,
  examCorrectCount,
  trainingExamLoading,
  trainingExamMatchesLocal,
  openTermsModal,
  agreeTerms,
  openTraining,
  startExam,
  selectAnswer,
  submitExam,
  closeTraining,
  loadTrainingPassed,
})

onMounted(() => {
  loadTrainingPassed()
  void load()
  // 收益看板（P1）：尽力而为旁路——失败静默隐藏该卡（ earnings 保持 null）
  getMyRiderEarnings().then((view) => { earnings.value = view }).catch(() => { earnings.value = null })
})

/** 收益看板（P1）：分→元展示（两位小数）；金额为结算口径（未结算单计 0）。 */
const earnings = ref<ErrandRiderEarningsView | null>(null)
function earningsYuan(minor: number): string {
  // P2 修复（2026-11-07）：浮点除法换算退出金额链路
  return formatYuanMinor(minor)
}

/** 收益看板卡 → 骑手收益页（明细/提现记录/可提现余额）。 */
function goRiderEarnings(): void {
  Taro.navigateTo({ url: '/v2/pages-trade/rider-earnings/index' }).catch(() => undefined)
}
</script>

<style lang="scss">
.v2-rider {
  min-height: 100vh;
  min-height: 100dvh;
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
  &__section { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__state { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary); }
  &__state--denied { color: var(--feige-danger-text); }
  &__meta { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.55; }
  &__hint { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); line-height: 1.55; }
  &__input {
    height: 84rpx; padding: 0 28rpx;
    background: var(--feige-field-bg);
    border: 2rpx solid transparent; border-radius: var(--feige-radius-md);
    font-size: calc(28rpx * var(--feige-font-scale, 1)); box-sizing: border-box; color: var(--feige-text);
  }
  &__row { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); display: flex; flex-wrap: wrap; gap: 14rpx; }
  &__option {
    padding: 12rpx 30rpx; border-radius: var(--feige-radius-full);
    border: 1rpx solid var(--feige-border); font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); background: var(--feige-surface);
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
  &__doc-preview {
    width: 240rpx; height: 240rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); align-self: flex-start;
  }
  &__primary {
    height: 88rpx; line-height: 88rpx; text-align: center; background: var(--feige-cta); color: var(--feige-on-cta);
    border: 0; border-radius: var(--feige-radius-full); font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 600;
    &::after { border: 0; }
    &:active { transform: scale(0.98); }
    &[disabled] { opacity: 0.45; }
  }
  &__error { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); }
  &__ok { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-success-text); }
  &__retry { margin: 8rpx auto 0; width: 240rpx; }
  &__link { color: var(--feige-primary); }
  &__training { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; flex-wrap: wrap; }
  &__mask {
    position: fixed; top: 0; left: 0; right: 0; bottom: 0;
    background: rgba(0, 0, 0, 0.55); z-index: var(--feige-z-sheet-mask);
    display: flex; align-items: flex-end; justify-content: center;
  }
  &__sheet {
    width: 100%; max-height: 88vh; box-sizing: border-box;
    background: var(--feige-surface); border-radius: 24rpx 24rpx 0 0;
    padding: 32rpx 28rpx calc(32rpx + env(safe-area-inset-bottom));
    display: flex; flex-direction: column; gap: 20rpx;
  }
  &__sheet-head { display: flex; flex-direction: column; gap: 6rpx; }
  &__sheet-body { height: 58vh; flex-shrink: 0; }
  &__terms-block { display: flex; flex-direction: column; gap: 10rpx; padding: 14rpx 0; }
  &__terms-title { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__terms-p { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.7; }
  &__terms-rich { display: block; font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text); line-height: 1.75; word-break: break-word; }
  &__q { display: flex; flex-direction: column; gap: 12rpx; padding: 18rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
  &__q-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); line-height: 1.5; }
  &__opt {
    padding: 16rpx 20rpx; border-radius: var(--feige-radius-md);
    border: 1rpx solid var(--feige-border); background: var(--feige-surface);
    font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5;
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  &__result { display: flex; flex-direction: column; gap: 10rpx; padding: 20rpx 0; }
}
</style>
