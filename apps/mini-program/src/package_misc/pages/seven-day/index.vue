<template>
  <view class="seven-day-page">
    <CustomNavBar title="Seven-day Match" show-back />

    <view class="seven-day-page__hero">
      <text class="seven-day-page__eyebrow">CURRENT BATCH</text>
      <text class="seven-day-page__batch">{{ batchNum || 'Unavailable' }}</text>
      <text class="seven-day-page__description">Join this batch to enter the matching square.</text>
    </view>

    <view v-if="loading" class="seven-day-page__state">Loading...</view>
    <view v-else-if="!batchNum" class="seven-day-page__state">This entry needs a configured batch.</view>

    <template v-else-if="userRecord">
      <view class="seven-day-page__card">
        <text class="seven-day-page__title">You are enrolled</text>
        <text class="seven-day-page__copy">Your profile is active in the current matching batch.</text>
        <text v-if="coupleRecord" class="seven-day-page__matched">A mutual match has been recorded.</text>
        <button class="seven-day-page__secondary" :loading="quitting" @tap="quitSquare">Leave matching square</button>
      </view>

      <view class="seven-day-page__card">
        <view class="seven-day-page__section-header">
          <text class="seven-day-page__title">My likes</text>
          <text class="seven-day-page__count">{{ myLikes.length }}</text>
        </view>
        <view v-if="squareLoading" class="seven-day-page__state seven-day-page__state--compact">Loading...</view>
        <view v-else-if="myLikes.length === 0" class="seven-day-page__empty">No one yet</view>
        <template v-if="!squareLoading && myLikes.length > 0">
          <view v-for="record in myLikes" :key="`mine-${record.id ?? record.targetUserId}`" class="seven-day-page__row">
            <view class="seven-day-page__person">
              <text class="seven-day-page__person-name">{{ displayPerson(record.targetUserId, record.targetNickname) }}</text>
              <text class="seven-day-page__person-meta">{{ record.targetUserId }}</text>
            </view>
            <button size="mini" class="seven-day-page__outline" :loading="actingOn === String(record.targetUserId)" @tap="toggleLike(String(record.targetUserId), 0)">Unlike</button>
          </view>
        </template>
      </view>

      <view class="seven-day-page__card">
        <view class="seven-day-page__section-header">
          <text class="seven-day-page__title">Likes received</text>
          <text class="seven-day-page__count">{{ receivedLikes.length }}</text>
        </view>
        <view v-if="squareLoading" class="seven-day-page__state seven-day-page__state--compact">Loading...</view>
        <view v-else-if="receivedLikes.length === 0" class="seven-day-page__empty">No new likes</view>
        <template v-if="!squareLoading && receivedLikes.length > 0">
          <view v-for="record in receivedLikes" :key="`received-${record.id ?? record.userId}`" class="seven-day-page__row">
            <view class="seven-day-page__person">
              <text class="seven-day-page__person-name">{{ displayPerson(record.userId, record.nickname) }}</text>
              <text class="seven-day-page__person-meta">{{ record.userId }}</text>
            </view>
            <button size="mini" class="seven-day-page__primary seven-day-page__primary--mini" :loading="actingOn === String(record.userId)" @tap="toggleLike(String(record.userId), 1)">Like back</button>
          </view>
        </template>
      </view>
    </template>

    <view v-else-if="batchNum" class="seven-day-page__card">
      <text class="seven-day-page__title">Join the batch</text>
      <text class="seven-day-page__copy">Your selections are used only for this matching batch.</text>

      <picker :range="sexLabels" :value="sexIndex" @change="selectSex">
        <view class="seven-day-page__field">{{ sexLabels[sexIndex] }}</view>
      </picker>
      <picker :range="educationLabels" :value="educationIndex" @change="selectEducation">
        <view class="seven-day-page__field">{{ educationLabels[educationIndex] }}</view>
      </picker>
      <button class="seven-day-page__primary" :loading="submitting" @tap="signup">Join now</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import Taro, { useLoad } from '@tarojs/taro'
import { computed, ref } from 'vue'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { socialApi, type SevenDayInfo, type SevenDayLikeRecord } from '@/services/api/social'

const batchNum = ref('')
const loading = ref(false)
const submitting = ref(false)
const quitting = ref(false)
const info = ref<SevenDayInfo | null>(null)
const sexOptions = [{ label: 'Female', value: '女' }, { label: 'Male', value: '男' }]
const educationOptions = [{ label: 'Undergraduate', value: '本科' }, { label: 'Graduate', value: '硕士' }, { label: 'Other', value: '其他' }]
const sexLabels = sexOptions.map((option) => option.label)
const educationLabels = educationOptions.map((option) => option.label)
const sexIndex = ref(0)
const educationIndex = ref(0)
const myLikes = ref<SevenDayLikeRecord[]>([])
const receivedLikes = ref<SevenDayLikeRecord[]>([])
const squareLoading = ref(false)
const actingOn = ref<string | null>(null)
const userRecord = computed(() => info.value?.userRecord ?? null)
const coupleRecord = computed(() => info.value?.coupleRecord ?? null)

const showError = (title: string) => Taro.showToast({ title, icon: 'none' })

const loadInfo = async () => {
  if (!batchNum.value) return
  loading.value = true
  try {
    info.value = await socialApi.sevenDayInfo(batchNum.value)
    if (info.value.userRecord) await loadSquareLists()
  } catch {
    showError('Unable to load this batch')
  } finally {
    loading.value = false
  }
}

const loadSquareLists = async () => {
  squareLoading.value = true
  try {
    const [mine, received] = await Promise.all([
      socialApi.sevenDayMyLikes(batchNum.value),
      socialApi.sevenDayWhoLikesMe(batchNum.value),
    ])
    myLikes.value = Array.isArray(mine) ? mine : []
    receivedLikes.value = Array.isArray(received) ? received : []
  } catch {
    showError('Unable to load likes')
  } finally {
    squareLoading.value = false
  }
}

const displayPerson = (id: unknown, nickname: unknown) => {
  if (typeof nickname === 'string' && nickname.trim()) return nickname.trim()
  return typeof id === 'string' && id.trim() ? id : 'Campus user'
}

const selectSex = (event: Event) => {
  sexIndex.value = Number((event as unknown as Taro.MpEvent).detail.value)
}

const selectEducation = (event: Event) => {
  educationIndex.value = Number((event as unknown as Taro.MpEvent).detail.value)
}

const signup = async () => {
  submitting.value = true
  try {
    await socialApi.sevenDaySignup({
      batchNum: batchNum.value,
      sex: sexOptions[sexIndex.value].value,
      education: educationOptions[educationIndex.value].value,
    })
    Taro.showToast({ title: 'Joined', icon: 'success' })
    await loadInfo()
  } catch {
    showError('Unable to join this batch')
  } finally {
    submitting.value = false
  }
}

const toggleLike = async (targetUserId: string, likeState: 0 | 1) => {
  if (!targetUserId || actingOn.value) return
  actingOn.value = targetUserId
  try {
    const result = await socialApi.sevenDayLike({ batchNum: batchNum.value, targetUserId, likeState })
    if (result.pairState === 1) Taro.showToast({ title: 'It is a mutual match', icon: 'success' })
    await loadSquareLists()
  } catch {
    showError('Unable to update like')
  } finally {
    actingOn.value = null
  }
}

const quitSquare = async () => {
  quitting.value = true
  try {
    await socialApi.sevenDayQuit(batchNum.value)
    Taro.showToast({ title: 'Left the square', icon: 'success' })
    await loadInfo()
  } catch {
    showError('Unable to leave the square')
  } finally {
    quitting.value = false
  }
}

useLoad((options) => {
  batchNum.value = options?.batchNum?.trim() || ''
  void loadInfo()
})
</script>

<style lang="scss">
.seven-day-page {
  min-height: 100vh;
  padding-bottom: env(safe-area-inset-bottom);
  background: var(--bg-primary);

  &__hero { padding: 48rpx 32rpx 32rpx; background: var(--secondary-bg); }
  &__eyebrow { display: block; color: var(--danger); font-size: var(--fs-20); }
  &__batch { display: block; margin-top: 8rpx; color: var(--danger); font-size: var(--fs-44); font-weight: 700; }
  &__description { display: block; margin-top: 12rpx; color: var(--danger); font-size: var(--fs-26); }
  &__state { padding: 64rpx 32rpx; color: var(--text-tertiary); text-align: center; }
  &__card { margin: 24rpx; padding: 32rpx; background: var(--bg-card); border-radius: 8rpx; }
  &__title { display: block; color: var(--text-primary); font-size: var(--fs-34); font-weight: 700; }
  &__copy { display: block; margin-top: 12rpx; color: var(--text-secondary); font-size: var(--fs-26); line-height: 1.6; }
  &__matched { display: block; margin-top: 20rpx; color: var(--success); font-size: var(--fs-26); }
  &__section-header { display: flex; align-items: center; justify-content: space-between; }
  &__count { color: var(--text-tertiary); font-size: var(--fs-24); }
  &__empty { padding-top: 24rpx; color: var(--text-tertiary); font-size: var(--fs-26); }
  &__row { display: flex; align-items: center; justify-content: space-between; gap: 20rpx; padding-top: 24rpx; }
  &__person { min-width: 0; flex: 1; }
  &__person-name, &__person-meta { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  &__person-name { color: var(--text-primary); font-size: var(--fs-28); }
  &__person-meta { margin-top: 4rpx; color: var(--text-tertiary); font-size: var(--fs-22); }
  &__outline { margin: 0; color: var(--danger); background: var(--bg-card); border: 1rpx solid #f9a8d4; }
  &__primary--mini { margin: 0; }
  &__state--compact { padding: 24rpx 0 0; }
  &__field { margin-top: 20rpx; padding: 24rpx; border: 1rpx solid var(--border-light); color: var(--text-primary); font-size: var(--fs-28); }
  &__primary, &__secondary { margin-top: 24rpx; font-size: var(--fs-28); }
  &__primary { color: #fff; background: #db2777; }
  &__secondary { color: var(--danger); background: var(--secondary-bg); }
}
</style>
