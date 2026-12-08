<template>
  <page-meta v-if="feigeWeappRuntime" :page-style="feigeFontScaleMeta" />
  <view class="v2-course feige-page">
    <feige-loading v-if="state === 'loading'" />

    <feige-error-phase v-else-if="state === 'error'" :text="errorText" :kind="errorKind" @retry="loadCourse" />

    <view v-else class="v2-course__body">
      <view class="v2-course__card">
        <text class="v2-course__title">{{ course?.name }}</text>
        <text class="v2-course__meta">{{ course?.code }}<template v-if="creditText"> · {{ creditText }}</template></text>
        <text class="v2-course__average">{{ averageText }}</text>
        <text class="v2-course__meta">{{ t('mini.course.ratingCount', { count: course?.rating.count ?? 0 }) }}</text>
      </view>

      <!-- 一人一课一条：已有自己的评课时把提交表单换成事实提示，改分走先删除再提交 -->
      <view v-if="!myRating" class="v2-course__card">
        <text class="v2-course__section">{{ t('mini.course.submitTitle') }}</text>
        <!-- 未选是空心 ☆：原来 10 颗全是实心灰星，一眼看上去像"已经给了满 10 颗"，
             而它其实是待打分控件（点第 n 颗 = n*0.5 分，上限 5.0；契约 scoreX10 ∈ 5..50）。 -->
        <view class="v2-course__stars">
          <text v-for="n in 10" :key="n" class="v2-course__star"
                :class="{ 'is-active': scoreX10 >= n * 5 }" @tap="pickScore(n * 5)">{{ scoreX10 >= n * 5 ? '★' : '☆' }}</text>
          <text class="v2-course__score">{{ scoreX10 > 0 ? (scoreX10 / 10).toFixed(1) : '—' }}</text>
        </view>
        <input v-model="comment" placeholder-class="feige-ph" cursor-spacing="20" class="v2-course__input" maxlength="1000"
               :placeholder="t('mini.course.commentPlaceholder')" />
        <button class="feige-pill" :disabled="submitting" @tap="submit">
          {{ submitting ? t('mini.common.processing') : t('mini.course.submit') }}
        </button>
      </view>
      <view v-else class="v2-course__card">
        <text class="v2-course__meta">{{ t('mini.course.ratedHint') }}</text>
      </view>

      <view class="v2-course__card">
        <text class="v2-course__section">{{ t('mini.course.ratingsTitle') }}</text>
        <view v-for="item in ratings" :key="item.id" class="v2-course__item">
          <text class="v2-course__item-score">{{ ratingLabel(item) }}</text>
          <text class="v2-course__item-text">{{ item.masked ? t('mini.course.maskedComment') : (item.comment || t('mini.course.noComment')) }}</text>
          <button v-if="selfUserId !== '' && item.authorId === selfUserId" class="v2-course__delete"
                  :disabled="removingRatingId === item.id"
                  @tap="removeRating(item)">{{ t('mini.course.delete') }}</button>
        </view>
        <text v-if="ratings.length === 0" class="v2-course__meta">{{ t('mini.course.emptyRatings') }}</text>
        <button v-if="ratingsHasMore" class="feige-pill" :disabled="ratingsLoadingMore" @tap="loadMoreRatings">
          {{ ratingsLoadingMore ? t('mini.common.processing') : t('mini.common.loadMore') }}
        </button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { feigeToast } from '../../shared/toast'
import { useMiniI18n } from '../../i18n'
import { usePageTitle } from '../../shared/use-page-title'
import { useFontScale } from '../../shared/theme'
import {
  deleteCourseRating,
  getCourse,
  listCourseRatings,
  submitCourseRating,
  type CourseDetail,
  type CourseRatingItem,
} from '../../services/api/campus'
import { me } from '../../services/api/identity'
import { errorTextOf, describePageError, type PageErrorKind, type PagePhase } from '../../pages/shared/page-utils'
import FeigeErrorPhase from '../../pages/shared/FeigeErrorPhase.vue'
import FeigeLoading from '../../pages/shared/FeigeLoading.vue'

/**
 * 课程详情 + 评课（V94 学生侧）。
 *
 * 契约事实：GET /courses/{id} 带评分聚合（count/average/distribution），跨校 403、不存在 404；
 * 评课一人一课一条（重复 409，改分必须删了再提交）；不可读评价仍占位（masked=true）。
 * 分数走 scoreX10 整数（5=0.5 星 … 50=5.0 星），绝不浮点传输。
 */
const PAGE_LIMIT = 20
const feigeWeappRuntime = process.env.TARO_ENV === 'weapp'
const { t } = useMiniI18n()
usePageTitle('mini.page.course')
const { pageMetaStyle: feigeFontScaleMeta } = useFontScale()

const courseId = (Taro.useRouter().params?.id ?? '').toString()
const state = ref<PagePhase>('loading')
const errorText = ref('')
const errorKind = ref<PageErrorKind>('error')
const course = ref<CourseDetail | null>(null)
const ratings = ref<CourseRatingItem[]>([])
const ratingsCursor = ref<string | null>(null)
const ratingsHasMore = ref(false)
const ratingsLoadingMore = ref(false)
// 删评分在途闸：确认弹窗后响应返回前连点只发一次 deleteCourseRating，避免并发重复删除
const removingRatingId = ref('')
const selfUserId = ref('')
const scoreX10 = ref(0)
const comment = ref('')
const submitting = ref(false)

const creditText = computed(() => course.value?.creditBps === undefined
  ? '' : t('mini.course.credit', { credit: (course.value.creditBps / 100).toFixed(1) }))
const averageText = computed(() => {
  const rating = course.value?.rating
  if (!rating || rating.count === 0 || !rating.average) return t('mini.course.noAverage')
  return t('mini.course.average', { average: rating.average })
})
const myRating = computed(() => ratings.value.find((item) => item.authorId === selfUserId.value))

async function loadCourse(): Promise<void> {
  if (!courseId) {
    errorText.value = t('mini.course.missingId')
    errorKind.value = 'missing'
    state.value = 'error'
    return
  }
  state.value = 'loading'
  errorText.value = ''
  try {
    course.value = await getCourse(courseId, { skipCache: true })
    const page = await listCourseRatings(courseId, { limit: PAGE_LIMIT })
    ratings.value = page.items
    ratingsCursor.value = page.nextCursor
    ratingsHasMore.value = page.hasMore
    state.value = 'success'
  } catch (cause) {
    const info = describePageError(cause)
    errorText.value = info.text
    errorKind.value = info.kind
    state.value = 'error'
  }
}

async function loadMoreRatings(): Promise<void> {
  if (!ratingsHasMore.value || ratingsLoadingMore.value) return
  ratingsLoadingMore.value = true
  try {
    const page = await listCourseRatings(courseId, { cursor: ratingsCursor.value ?? undefined, limit: PAGE_LIMIT })
    ratings.value = [...ratings.value, ...page.items]
    ratingsCursor.value = page.nextCursor
    ratingsHasMore.value = page.hasMore
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.common.loadMoreFailed')))
  } finally {
    ratingsLoadingMore.value = false
  }
}

async function loadSelf(): Promise<void> {
  try {
    selfUserId.value = (await me()).userId
  } catch {
    selfUserId.value = ''
  }
}

function pickScore(value: number): void {
  scoreX10.value = value
}

async function submit(): Promise<void> {
  if (submitting.value) return
  if (scoreX10.value < 5) {
    feigeToast(t('mini.course.needScore'))
    return
  }
  submitting.value = true
  try {
    const created = await submitCourseRating(courseId, {
      scoreX10: scoreX10.value,
      ...(comment.value.trim() === '' ? {} : { comment: comment.value.trim() }),
    })
    ratings.value = [created, ...ratings.value]
    scoreX10.value = 0
    comment.value = ''
    course.value = await getCourse(courseId, { skipCache: true })
    feigeToast(t('mini.course.submitSucceeded'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.course.submitFailed')))
  } finally {
    submitting.value = false
  }
}

async function removeRating(item: CourseRatingItem): Promise<void> {
  if (removingRatingId.value) return
  const confirmed = await Taro.showModal({ title: t('mini.misc.notice'), content: t('mini.course.deleteConfirm') })
  if (!confirmed.confirm) return
  removingRatingId.value = item.id
  try {
    await deleteCourseRating(item.id)
    ratings.value = ratings.value.filter((row) => row.id !== item.id)
    course.value = await getCourse(courseId, { skipCache: true })
    feigeToast(t('mini.course.deleteSucceeded'))
  } catch (cause) {
    feigeToast(errorTextOf(cause, t('mini.course.deleteFailed')))
  } finally {
    removingRatingId.value = ''
  }
}

function ratingLabel(item: CourseRatingItem): string {
  return (item.scoreX10 / 10).toFixed(1)
}

onMounted(() => {
  void loadCourse()
  void loadSelf()
})

defineExpose({ state, errorText, course, ratings, scoreX10, comment, submitting, myRating, averageText,
  creditText, pickScore, submit, removeRating, removingRatingId, ratingLabel, loadCourse, loadMoreRatings })
</script>

<style lang="scss">
.v2-course {
  min-height: 100ah;
  min-height: 100dvh;
  background: var(--feige-bg);
  &__body { padding: 24rpx 28rpx calc(48rpx + env(safe-area-inset-bottom)); display: flex; flex-direction: column; gap: 20rpx; }
  &__card { background: var(--feige-surface); border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-md); padding: var(--feige-card-pad); display: flex; flex-direction: column; gap: 10rpx; }
  &__title { font-size: calc(36rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-text); }
  &__meta { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__average { font-size: calc(32rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-primary, #000000); }
  &__section { font-size: calc(26rpx * var(--feige-font-scale, 1)); font-weight: 600; color: var(--feige-text); }
  &__stars { display: flex; align-items: center; gap: 8rpx; flex-wrap: wrap; }
  &__star { font-size: calc(40rpx * var(--feige-font-scale, 1)); color: var(--feige-text-tertiary); }
  &__star.is-active { color: var(--feige-gold); }
  &__score { font-size: calc(26rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); margin-left: 8rpx; }
  &__input { border: 1PX solid var(--feige-border-strong); border-radius: var(--feige-radius-sm); padding: 14rpx 16rpx; font-size: calc(26rpx * var(--feige-font-scale, 1)); }
  &__item { display: flex; align-items: flex-start; gap: 14rpx; padding: 14rpx 0; border-bottom: var(--feige-divider-width) solid var(--feige-divider-color); }
  &__item-score { font-size: calc(28rpx * var(--feige-font-scale, 1)); font-weight: 700; color: var(--feige-gold); }
  &__item-text { flex: 1; font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-text-secondary); word-break: break-all; }
  &__delete { font-size: calc(24rpx * var(--feige-font-scale, 1)); color: var(--feige-danger-text); background: none; border: none; }
}
</style>
