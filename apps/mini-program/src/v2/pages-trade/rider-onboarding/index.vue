<template>
  <!-- ══════ 顶部壳（低代码可配区） start ══════ -->
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <!-- ══════ 顶部壳 end ══════ -->
  <view class="v2-rider">
    <!-- ══════ 业务芯（硬编码） start ══════ -->
    <view v-if="phase === 'loading'" class="feige-phase"><view class="feige-spinner" /><text>{{ t('mini.common.loading') }}</text></view>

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
          <text v-if="(eligibility.denialCodes ?? []).length > 0" class="v2-rider__meta">{{ t('mini.riderOnboarding.denialCodesPrefix') }}{{ (eligibility.denialCodes ?? []).join('、') }}</text>
          <text v-if="(eligibility.requiredDocuments ?? []).length > 0" class="v2-rider__meta">{{ t('mini.riderOnboarding.requiredDocsPrefix') }}{{ docLabels(eligibility.requiredDocuments ?? []).join('、') }}</text>
          <text v-if="(eligibility.submittedDocuments ?? []).length > 0" class="v2-rider__meta">{{ t('mini.riderOnboarding.submittedDocsPrefix') }}{{ docLabels(eligibility.submittedDocuments ?? []).join('、') }}</text>
          <text class="v2-rider__meta">{{ t('mini.riderOnboarding.evaluatedAtPrefix') }}{{ formatDateTime(eligibility.evaluatedAt) }}</text>
          <text v-if="eligibility.riderTermsVersion" class="v2-rider__meta">{{ t('mini.riderOnboarding.termsVersionPrefix') }}{{ eligibility.riderTermsVersion }}</text>
        </template>
        <text v-else class="v2-rider__meta">{{ eligibilityError || t('mini.riderOnboarding.noEvaluation') }}</text>
      </view>

      <!-- 已入驻（非驳回态）：档案 + 编辑；驳回态骑手隐藏档案卡、改走下方补件重提 -->
      <template v-if="profile && !eligibility?.deniedReason">
        <view class="v2-rider__card">
          <text class="v2-rider__section">{{ t('mini.tpl.my-rider-profile') }}</text>
          <text class="v2-rider__state">{{ RIDER_STATE_LABELS[profile.state] ?? profile.state }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.service-areas') }}{{ profile.serviceAreas.join('、') || t('mini.common.notSet') }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.vehicle') }}{{ VEHICLE_LABELS[profile.vehicleType ?? ''] ?? t('mini.common.notSet') }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.online-status') }}{{ profile.online ? t('mini.tpl.online') : t('mini.tpl.offline') }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.completed') }}{{ profile.completedCount ?? 0 }} {{ t('mini.tpl.orders') }}</text>
          <text v-if="profile.positiveRateBps !== undefined" class="v2-rider__meta">{{ t('mini.tpl.positive-rate') }}{{ bpsText(profile.positiveRateBps) }}</text>
          <text class="v2-rider__meta">{{ t('mini.tpl.updated') }}{{ formatDateTime(profile.updatedAt) }}</text>
        </view>

        <view class="v2-rider__card">
          <text class="v2-rider__section">{{ t('mini.tpl.edit-profile') }}</text>
          <input v-model="serviceAreasText" class="v2-rider__input" :placeholder="t('mini.tpl.service-areas-comma-separated-e-g-east-west')" />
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
          <image
            v-if="docPreviews[doc.value]"
            class="v2-rider__doc-preview"
            :src="docPreviews[doc.value]"
            mode="aspectFill"
          />
        </view>
        <text v-if="docError" class="v2-rider__error">{{ docError }}</text>

        <!-- 规则培训：提交审核前必须通过（结果存本地 storage，纯前端门禁） -->
        <view class="v2-rider__training">
          <text class="v2-rider__meta">
            {{ trainingPassed ? t('mini.tpl.rules-training-exam-passed-80-to-pass') : t('mini.tpl.rules-training-exam-complete-and-pass-before-sub') }}
          </text>
          <button class="v2-rider__option-btn" @tap="openTraining">
            {{ trainingPassed ? t('mini.tpl.view-training-retake-exam') : t('mini.tpl.start-training-exam') }}
          </button>
        </view>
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

    <!-- ══════ 骑手服务协议正文弹层（纯前端静态文案） ══════ -->
    <view v-if="termsModalVisible" class="v2-rider__mask">
      <view class="v2-rider__sheet">
        <view class="v2-rider__sheet-head">
          <text class="v2-rider__section">{{ t('mini.tpl.rider-service-agreement-2') }}</text>
          <text v-if="riderTermsVersion" class="v2-rider__meta">{{ t('mini.tpl.current-version') }}{{ riderTermsVersion }}</text>
        </view>
        <scroll-view scroll-y class="v2-rider__sheet-body">
          <view v-for="section in TERMS_SECTIONS" :key="section.title" class="v2-rider__terms-block">
            <text class="v2-rider__terms-title">{{ section.title }}</text>
            <text v-for="(p, pi) in section.paragraphs" :key="pi" class="v2-rider__terms-p">{{ p }}</text>
          </view>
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
            <text class="v2-rider__meta">{{ t('mini.tpl.about-3-minutes-to-read-then-take-the-exam') }}{{ EXAM_QUESTIONS.length }} {{ t('mini.tpl.multiple-choice-questions') }}{{ PASS_SCORE }} {{ t('mini.tpl.points-to-pass') }}</text>
          </view>
          <scroll-view scroll-y class="v2-rider__sheet-body">
            <view v-for="section in TRAINING_SECTIONS" :key="section.title" class="v2-rider__terms-block">
              <text class="v2-rider__terms-title">{{ section.title }}</text>
              <text v-for="(p, pi) in section.paragraphs" :key="pi" class="v2-rider__terms-p">{{ p }}</text>
            </view>
          </scroll-view>
          <button class="v2-rider__primary" @tap="startExam">{{ t('mini.tpl.i-have-read-it-start-the-exam') }}</button>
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
              {{ examPassed ? (examError ? t('mini.tpl.passed-but-not-recorded-by-the-server') : t('mini.tpl.congratulations-you-passed-the-training-exam')) : t('mini.tpl.not-passed-do-not-worry-you-can-retake-it') }}
            </text>
            <text class="v2-rider__meta">{{ t('mini.tpl.score') }}{{ examScore }} {{ t('mini.tpl.points-correct') }} {{ correctCount }}/{{ EXAM_QUESTIONS.length }}{{ t('mini.tpl.pass-mark') }} {{ PASS_SCORE }} {{ t('mini.tpl.points-each') }}</text>
            <text v-if="examError" class="v2-rider__error">{{ examError }}</text>
          </view>
          <button v-if="examPassed && examError" class="v2-rider__primary" :disabled="examSubmitting" @tap="submitExam">
            {{ examSubmitting ? t('mini.common.submitting') : t('mini.tpl.resubmit-score') }}
          </button>
          <button v-if="!examPassed" class="v2-rider__primary" @tap="startExam">{{ t('mini.tpl.retake-exam') }}</button>
          <button v-if="!examError" class="v2-rider__primary" @tap="closeTraining">{{ examPassed ? t('mini.tpl.done-back-to-application') : t('mini.tpl.close') }}</button>
        </template>
      </view>
    </view>
    <!-- ══════ 业务芯 end ══════ -->
  </view>
</template>

<script setup lang="ts">
import { useFontScale } from '../../shared/theme'
import { useMiniI18n } from '../../i18n'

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
import Taro from '@tarojs/taro'
import { V2ApiError } from '../../services/api/client'
import { uploadMediaFile } from '../../services/api/media'
import { getMyRiderEligibility, getMyRiderProfile, submitMyRiderEligibility, submitMyRiderTrainingExam, updateMyRiderProfile } from '../../services/api/trade'
import type { RiderEligibility, RiderProfile } from '../../services/api/trade'
import type { components } from '@api-schema'
import { errorTextOf, formatDateTime, describePageError, type PageErrorKind } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'

// weapp 无全局 DOM：字号令牌经 page-meta page-style 注入页面根节点（H5 由 theme.ts 写 documentElement）
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

type RiderEligibilitySubmitInput = components['schemas']['RiderEligibilitySubmitRequest']
type RiderProfileUpdateInput = components['schemas']['RiderProfileUpdateRequest']
type DocType = RiderEligibilitySubmitInput['documents'][number]['type']

const DOC_TYPES = [
  { value: 'STUDENT_CARD', get label() { return t('mini.enums.data.student-id-card') } },
  { value: 'ID_CARD', label: '身份证' },
  { value: 'HEALTH_CODE', label: '健康码' },
  { value: 'VEHICLE_LICENSE', label: '车辆行驶证' },
] as const

const VEHICLE_OPTIONS = [
  { value: 'ON_FOOT', get label() { return t('mini.enums.data.walking') } },
  { value: 'BICYCLE', get label() { return t('mini.enums.data.bicycle') } },
  { value: 'ELECTRIC', get label() { return t('mini.enums.data.e-bike') } },
  { value: 'CAR', get label() { return t('mini.enums.data.car') } },
] as const

const RIDER_STATE_LABELS: Record<string, string> = {
  get NONE() { return t('mini.enums.data.documents-not-submitted') },
  PENDING: t('mini.common.pendingReview'),
  get ACTIVE() { return t('mini.enums.data.accepting-orders') },
  get SUSPENDED() { return t('mini.enums.data.disabled') },
  DENIED: t('mini.common.rejected'),
}

const VEHICLE_LABELS: Record<string, string> = {
  get ON_FOOT() { return t('mini.enums.data.walking') },
  get BICYCLE() { return t('mini.enums.data.bicycle') },
  get ELECTRIC() { return t('mini.enums.data.e-bike') },
  get CAR() { return t('mini.enums.data.car') },
}

/**
 * 骑手服务协议正文：纯前端静态文案，仅用于入驻前展示与勾选确认。
 * 服务条款版本号仍以服务端 riderTermsVersion 为准（提交时原样回传），此处不替代契约字段。
 */
const TERMS_SECTIONS: { title: string; paragraphs: string[] }[] = [
  {
    get title() { return t('mini.enums.data.article-1-service-scope-and-cooperation') },
    paragraphs: [
      '1.1 肥哥校园平台（以下简称"平台"）通过小程序为校园内用户与骑手提供跑腿、外卖及代购等配送信息撮合服务。',
      '1.2 骑手为平台独立合作方，与平台之间不构成劳动、雇佣或劳务派遣关系；骑手自行安排上线时间、服务区域与交通工具。',
      '1.3 骑手须完成实名认证、上传资质材料并通过平台审核后，方可在服务区域内承接订单。',
    ],
  },
  {
    get title() { return t('mini.enums.data.article-2-rider-rights-and-duties') },
    paragraphs: [
      '2.1 骑手有权按照平台公示的计价规则获得配送报酬。',
      '2.2 骑手应在订单预估时间内准时送达，取餐、送达环节保持通讯畅通，及时回应用户与平台联系。',
      '2.3 骑手应妥善保管配送物品，轻拿轻放，保持包装完整；汤品竖直放置，避免洒漏。',
      '2.4 骑手应文明服务、礼貌用语，遵守交通规则，配送途中注意自身与他人安全。',
    ],
  },
  {
    get title() { return t('mini.enums.data.article-3-fees-settlement-and-withdrawal') },
    paragraphs: [
      '3.1 订单完成并经用户确认送达后，配送费于 T+1 日结算至骑手账户余额。',
      '3.2 骑手可在余额页面申请提现，提现手续费按平台公示标准收取，具体以提现页面实时显示为准。',
      '3.3 因订单取消、用户投诉、保险理赔等产生的扣款，平台将在结算明细中逐项列明，骑手可随时核对。',
    ],
  },
  {
    get title() { return t('mini.enums.data.article-4-privacy-and-data-protection') },
    paragraphs: [
      '4.1 骑手不得向任何第三方泄露用户姓名、电话、宿舍地址等个人信息。',
      '4.2 骑手不得私下添加用户微信、电话等联系方式，不得引导或接受用户线下交易、私下转账。',
      '4.3 配送完成后，用户信息不得截图、录音、拍照留存，不得用于本次配送以外的任何用途。',
    ],
  },
  {
    get title() { return t('mini.enums.data.article-5-liability-for-breach') },
    paragraphs: [
      '5.1 发生超时送达、无理由取消订单、服务态度投诉等行为的，平台视情节轻重依次采取口头警告、违规扣分处理。',
      '5.2 累计扣分达到平台阈值的，暂停接单权限；存在私拿餐品、泄露隐私、私下交易、伪造凭证等严重违规行为的，平台将永久封禁骑手账号。',
      '5.3 因骑手原因造成用户餐品损坏、遗失或信息泄露的，骑手应按平台规则承担相应赔偿责任。',
    ],
  },
  {
    get title() { return t('mini.enums.data.article-6-miscellaneous') },
    paragraphs: [
      '6.1 平台可根据运营与监管需要更新本协议，更新后将在入驻页面提示，骑手需重新阅读并确认后方可继续接单。',
      '6.2 本协议自骑手勾选同意并通过平台审核之日起生效。',
    ],
  },
]

/** 培训读本：配送规范 / 食品安全 / 用户沟通 / 异常处理，约 3 分钟读完。 */
const TRAINING_SECTIONS: { title: string; paragraphs: string[] }[] = [
  {
    get title() { return t('mini.enums.data.1-delivery-rules') },
    paragraphs: [
      '准时送达：在订单预估时间内送达，到达取餐点与收货点后及时联系对接人，不拖延。',
      '核对订单：取餐时核对商家名称、餐品与数量，避免拿错餐品；错单会直接导致用户投诉。',
      '包装完整：配送中轻拿轻放，汤品、饮品竖直放置，不挤压、不踩踏包裹。',
    ],
  },
  {
    get title() { return t('mini.enums.data.2-food-safety') },
    paragraphs: [
      '餐饮配送全程保持密封，途中不得开箱查看、不得品尝用户餐品。',
      '须持有效健康证明上岗，保持个人与手部清洁，配送时着装整洁。',
      '食品不得与清洁剂、有异味或可能污染的物品混装。',
      '发现餐品洒漏、变质或包装破损，立即拍照上报商家与平台，不得自行重新封装或食用。',
    ],
  },
  {
    get title() { return t('mini.enums.data.3-user-communication') },
    paragraphs: [
      '联系用户时使用礼貌用语，主动自报"肥哥校园骑手"身份。',
      '用户询问进度时如实告知当前位置与预计送达时间，不隐瞒、不夸大。',
      '遇到争议保持冷静，优先通过平台客服协调解决，不与用户争吵、不言语冲突。',
    ],
  },
  {
    get title() { return t('mini.enums.data.4-exception-handling') },
    paragraphs: [
      '商家出餐慢：先与商家确认出餐时间，再及时告知用户预计延迟，必要时上报平台。',
      '用户不在家：先电话或消息联系，按平台指引放置到指定位置或等待，不擅自丢弃或带走商品。',
      '商品损坏或遗失：保留现场照片证据，第一时间上报平台，由平台判定责任，不私下赔偿了事。',
      '预计超时：遇到交通管制、恶劣天气等突发情况可能超时的，第一时间通知用户与平台说明情况。',
    ],
  },
]

/** 考试题库：配送规范 6 题、食品安全 5 题、用户沟通 4 题、异常处理 5 题，共 20 题。 */
const EXAM_QUESTIONS: { category: string; question: string; options: string[]; answer: number }[] = [
  { category: t('mini.common.deliveryNorm'), question: '取餐时骑手首先应当做什么？', options: ['直接拿走最近的餐品', '核对商家、餐品与数量，确认是自己的订单', '先拍照发朋友圈', '催促商家快点出餐'], answer: 1 },
  { category: t('mini.common.deliveryNorm'), question: '配送途中对餐品包装的正确做法是？', options: ['随意堆叠挤压', '轻拿轻放，汤品竖直放置', '打开检查一下', '放在车尾任由颠簸'], answer: 1 },
  { category: t('mini.common.deliveryNorm'), question: '骑手应当在什么时间内完成送达？', options: ['想什么时候送就什么时候送', '在订单预估时间内准时送达', '至少晚两小时', '第二天再说'], answer: 1 },
  { category: t('mini.common.deliveryNorm'), question: '订单送达后正确的做法是？', options: ['放下就走，不打招呼', '礼貌交付并请用户确认签收', '让用户自己找', '拍照发群里'], answer: 1 },
  { category: t('mini.common.deliveryNorm'), question: '配送途中关于交通安全，正确的是？', options: ['闯红灯抢时间', '逆行更快', '遵守交通规则，注意安全', '边骑车边看手机'], answer: 2 },
  { category: t('mini.common.deliveryNorm'), question: '到达收货点后联系不上用户，应？', options: ['直接把餐扔掉', '电话或留言后按平台流程等待或上报', '自己吃掉', '放着不管'], answer: 1 },
  { category: t('mini.common.foodSafety'), question: '餐饮配送途中，骑手是否可以打开餐盒查看？', options: ['饿了就可以吃', '可以偷偷尝一口', '不可以，须全程密封', '包装松了就打开看看'], answer: 2 },
  { category: t('mini.common.foodSafety'), question: '关于骑手健康要求，正确的是？', options: ['不需要任何证明', '持有效健康证明上岗，保持手部清洁', '生病也可以继续送餐', '只要戴口罩就行'], answer: 1 },
  { category: t('mini.common.foodSafety'), question: '食品可以与下列哪类物品混装？', options: ['清洁剂', '有异味的物品', '未拆封的同类餐品', '刚喷过的杀虫剂'], answer: 2 },
  { category: t('mini.common.foodSafety'), question: '发现餐品洒漏，骑手应当？', options: ['自己重新封装继续送', '吃掉损失部分', '拍照留存并上报商家与平台', '默默送给用户'], answer: 2 },
  { category: t('mini.common.foodSafety'), question: '配送中发现餐品明显变质发馊，应？', options: ['照样送给用户', '立即上报并停止配送，不擅自处理', '倒掉了事', '加调料掩盖'], answer: 1 },
  { category: t('mini.common.userComm'), question: '电话联系用户时，正确的开场白是？', options: ['喂，你的外卖到了没？', '您好，我是肥哥校园骑手，您的订单已到或即将到达', '喂，下来拿！', '谁是订单联系人？'], answer: 1 },
  { category: t('mini.common.userComm'), question: '用户询问配送进度时，骑手应？', options: ['不耐烦挂断', '如实告知当前位置和预计时间', '撒谎说马上到', '不回复'], answer: 1 },
  { category: t('mini.common.userComm'), question: '与用户发生争议时，正确的做法是？', options: ['与用户争吵', '言语威胁用户', '保持冷静，通过平台客服协调处理', t('mini.common.blacklistUser')], answer: 2 },
  { category: t('mini.common.userComm'), question: '骑手能否私下添加用户微信或电话？', options: ['可以，方便下次联系', '用户同意就可以', '不可以，属于违规行为', '偶尔可以'], answer: 2 },
  { category: t('mini.common.abnormalHandling'), question: '商家出餐明显慢于预估时间，骑手应？', options: ['直接取消订单', '催促并与商家确认出餐时间，及时告知用户', '在店门口玩手机等', '拿走别家餐品顶替'], answer: 1 },
  { category: t('mini.common.abnormalHandling'), question: '到达后用户不在宿舍，正确处理方式是？', options: ['把餐放在走廊角落', '电话或留言联系，按平台指引放置指定位置或等待并上报', '带走自己吃', '扔到垃圾桶'], answer: 1 },
  { category: t('mini.common.abnormalHandling'), question: '配送途中商品损坏，骑手应？', options: ['隐瞒不报', '私下赔钱给用户了事', '拍照保留证据并上报平台，由平台判定责任', '把坏的扔了重买'], answer: 2 },
  { category: t('mini.common.abnormalHandling'), question: '遇交通堵塞预计会超时，骑手应？', options: ['不通知任何人', '第一时间通知用户和平台说明情况', '加速逆行', t('mini.common.cancelOrder')], answer: 1 },
  { category: t('mini.common.abnormalHandling'), question: '取餐时发现拿错了别家餐品，应？', options: ['将错就错送过去', '立即停止配送并联系商家或平台客服处理', '把餐扔掉', '私自带回家'], answer: 1 },
]

/** 考试及格线：80 分（20 题需答对 16 题）。 */
const PASS_SCORE = 80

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

// ---------- 规则培训考试（本地出题、服务端记账） ----------
const TRAINING_PASS_KEY = 'v2_rider_training_passed'
const trainingPassed = ref(false)
const trainingView = ref<'none' | 'reading' | 'exam' | 'result'>('none')
/** 题号 -> 选中选项下标 */
const examAnswers = ref<Record<number, number>>({})
const examScore = ref(0)
const examPassed = ref(false)
/** 成绩提交中（POST /me/training-pass 在途）：按钮防连点 */
const examSubmitting = ref(false)
/** 成绩提交失败原因（服务端拒绝/网络失败）：未记上就不置通过标记，如实展示而非静默标绿 */
const examError = ref('')
const answeredCount = computed(() => Object.keys(examAnswers.value).length)
const correctCount = computed(() =>
  EXAM_QUESTIONS.reduce((sum, q, i) => sum + (examAnswers.value[i] === q.answer ? 1 : 0), 0),
)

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
    serverErrorLines.value = [t('mini.tpl.terms-version-is-unavailable-the-rider-applicati')]
    return
  }
  if (!acceptedTerms.value) {
    serverErrorLines.value = ['请先阅读并同意骑手服务协议']
    return
  }
  // 培训考试门禁：纯前端判定，未通过不允许提交审核
  if (!trainingPassed.value) {
    serverErrorLines.value = [`请先完成骑手规则培训并通过考试（${PASS_SCORE}分及格，可重考）`]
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

// ---------- 协议正文弹层 ----------

function openTermsModal(): void {
  termsModalVisible.value = true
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
  examAnswers.value = {}
  trainingView.value = 'reading'
}

function startExam(): void {
  examAnswers.value = {}
  examScore.value = 0
  examPassed.value = false
  trainingView.value = 'exam'
}

function selectAnswer(qi: number, oi: number): void {
  examAnswers.value = { ...examAnswers.value, [qi]: oi }
}

async function submitExam(): Promise<void> {
  if (examSubmitting.value) return
  examError.value = ''
  const correct = correctCount.value
  examScore.value = Math.round((correct * 100) / EXAM_QUESTIONS.length)
  examPassed.value = examScore.value >= PASS_SCORE
  if (!examPassed.value) {
    trainingView.value = 'result'
    return
  }
  // 本地及格后必须让服务端记账（training_passed_at 列）：列才是 submitMyRiderEligibility 的最终闸，
  // 本地 storage 只是体验缓存。记不上就不置通过标记——标记与列不一致时以列为准，
  // 先绿后红比诚实标红更难排查。
  examSubmitting.value = true
  try {
    await submitMyRiderTrainingExam({ score: examScore.value })
    trainingPassed.value = true
    try { Taro.setStorageSync(TRAINING_PASS_KEY, '1') } catch { /* 存储不可用不阻断本次通过事实 */ }
  } catch (cause) {
    examError.value = errorTextOf(cause, '成绩提交失败，请重试')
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
  correctCount,
  PASS_SCORE,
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
  &__doc-preview {
    width: 240rpx; height: 240rpx; border-radius: var(--feige-radius-md);
    background: var(--feige-surface-muted); align-self: flex-start;
  }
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
  &__link { color: var(--feige-primary); }
  &__training { display: flex; align-items: center; justify-content: space-between; gap: 16rpx; flex-wrap: wrap; }
  &__mask {
    position: fixed; top: 0; left: 0; right: 0; bottom: 0;
    background: rgba(0, 0, 0, 0.55); z-index: 1000;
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
  &__terms-title { font-size: calc(27rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__terms-p { font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.7; }
  &__q { display: flex; flex-direction: column; gap: 12rpx; padding: 18rpx 0; border-bottom: 1rpx solid var(--feige-border); }
  &__q-title { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); line-height: 1.5; }
  &__opt {
    padding: 16rpx 20rpx; border-radius: var(--feige-radius-md);
    border: 1rpx solid var(--feige-border); background: var(--feige-surface);
    font-size: calc(25rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); line-height: 1.5;
    &--active { background: var(--feige-primary-soft); border-color: transparent; color: var(--feige-primary); font-weight: 600; }
  }
  &__result { display: flex; flex-direction: column; gap: 10rpx; padding: 20rpx 0; }
}
</style>
