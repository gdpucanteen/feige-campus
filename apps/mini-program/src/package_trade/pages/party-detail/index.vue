<template>
  <view class="party-detail">
    <CustomNavBar :title="t('组局详情')" show-back />
    <view v-if="loading" class="detail-loading"><text>{{ t('加载中...') }}</text></view>
    <view v-else-if="detail" class="detail">
      <!-- BUG-5修复: 字段对齐后端 Party 实体 title/detail/address/numJoin/num/time -->
      <text class="detail__title">{{ detail.title }}</text>
      <text class="detail__content">{{ detail.detail }}</text>
      <view class="detail__meta">
        <text>📍 {{ detail.address || t('未知') }}</text>
        <text>👥 {{ detail.numJoin || 0 }}/{{ detail.num || '∞' }}</text>
        <text>⏰ {{ formatTime(detail.time) }}</text>
        <!-- P0-5: 费用语义透明化 — AA 一律标注"线下结算，平台不代收款"，杜绝"显示AA实际无人收款"的假象 -->
        <text v-if="detail.payType">💰 {{ payTypeText }}</text>
      </view>

      <!-- P0-4: 状态机 — 按组局状态/满员态/已加入态显隐操作 -->
      <view v-if="!isActive" class="detail__state-bar detail__state-bar--ended">
        <text>{{ statusText }}</text>
      </view>
      <view v-else-if="isCreator" class="detail__actions">
        <button class="detail__btn" @tap="goManage">{{ t('管理组局') }}</button>
      </view>
      <view v-else-if="joined" class="detail__actions">
        <button class="detail__btn detail__btn--leave" :disabled="acting" @tap="handleLeave">
          {{ t('退出组局') }}
        </button>
      </view>
      <view v-else-if="isFull" class="detail__state-bar detail__state-bar--full">
        <text>{{ t('该组局人数已满') }}</text>
      </view>
      <view v-else class="detail__actions">
        <button class="detail__btn" :disabled="acting" @tap="handleJoin">{{ t('加入组局') }}</button>
      </view>
    </view>
    <!-- 加载失败/不存在：区分网络错误（可重试）与不存在 -->
    <view v-else class="detail-empty">
      <text style="font-size: 80rpx">🎉</text>
      <text class="detail-empty__text">{{ loadFailed ? t('加载失败，请重试') : t('组局不存在或已被删除') }}</text>
      <button v-if="loadFailed" class="detail-empty__btn" @tap="loadDetail">{{ t('重试') }}</button>
      <button v-else class="detail-empty__btn" @tap="goBack">{{ t('返回列表') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { partyApi, request } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// BUG-5修复: 本地类型对齐后端 Party 实体字段（services 层 PartyVO 字段名与实体不符，此处不再依赖）
interface PartyDetail {
  id: string
  title?: string
  detail?: string
  address?: string
  numJoin?: number
  num?: number
  time?: string
  // 后端 Party.status: 0=已关闭 1=进行中 2=已结束
  status?: number
  userId?: string
  payType?: string
  price?: number | string
  createTime?: string
}

const auth = useAuthStore()
const detail = ref<PartyDetail | null>(null)
const loading = ref(true)
const loadFailed = ref(false)
const joined = ref(false)
const acting = ref(false)
const id = ref('')

useLoad((options) => { id.value = options?.id || ''; if (id.value) loadDetail(); else { Taro.showToast({ title: t('参数错误'), icon: 'none' }); loading.value = false } })

const loadDetail = async () => {
  loading.value = true
  loadFailed.value = false
  try {
    detail.value = await partyApi.detail(id.value) as unknown as PartyDetail
    // P0-4: 查询当前用户是否已加入（后端轻量端点，不受 applicants 创建者权限限制）
    joined.value = false
    try {
      const res = await request<boolean>({ url: `/v1/party/${id.value}/joined` })
      joined.value = res === true
    } catch { /* 查询失败按未加入处理，加入时后端仍会兜底校验 */ }
  } catch {
    detail.value = null
    loadFailed.value = true
  } finally {
    loading.value = false
  }
}

// P0-4: 状态机计算属性
const isActive = computed(() => detail.value?.status === 1)
const isFull = computed(() => {
  const d = detail.value
  if (!d) return false
  const max = d.num || 0
  return max > 0 && (d.numJoin || 0) >= max
})
const isCreator = computed(() => !!auth.user?.id && !!detail.value && auth.user.id === detail.value.userId)

const statusText = computed(() => {
  if (!detail.value) return ''
  if (detail.value.status === 2) return t('该组局已结束')
  if (detail.value.status === 0) return t('该组局已关闭')
  return ''
})

// P0-5: 支付方式文案映射 — 旧数据'AA制'与新'到店AA'统一标注线下结算语义
const payTypeText = computed(() => {
  const pt = detail.value?.payType || ''
  if (pt.includes('AA')) return t('到店AA（线下结算，平台不代收款）')
  if (pt.includes('发起人') || pt.includes('我请客')) return t('发起人请客')
  if (pt.includes('应邀人')) return t('应邀人承担')
  if (pt.includes('免费')) return t('免费')
  return pt
})

const handleJoin = async () => {
  if (acting.value) return
  acting.value = true
  try {
    await partyApi.join(id.value)
    Taro.showToast({ title: t('加入成功'), icon: 'success' })
    joined.value = true
    loadDetail()
  } catch (e) {
    Taro.showToast({ title: e instanceof Error && e.message ? e.message : t('操作失败'), icon: 'none' })
  } finally {
    acting.value = false
  }
}

const handleLeave = () => {
  Taro.showModal({
    title: t('退出组局'),
    content: t('确定退出该组局吗？名额将同步释放'),
    success: async (res) => {
      if (!res.confirm) return
      if (acting.value) return
      acting.value = true
      try {
        // 直调 request: services/api 的 partyApi 无 leave 封装（本轮不修改 services/api）
        await request<void>({ url: `/v1/party/${id.value}/leave`, method: 'POST' })
        Taro.showToast({ title: t('已退出'), icon: 'none' })
        joined.value = false
        loadDetail()
      } catch (e) {
        Taro.showToast({ title: e instanceof Error && e.message ? e.message : t('操作失败'), icon: 'none' })
      } finally {
        acting.value = false
      }
    },
  })
}

const goManage = () => {
  Taro.navigateTo({ url: `/package_trade/pages/party/manage/index?id=${id.value}` })
}

// 后端 LocalDateTime 以 ISO "T" 分隔输出，展示时转空格
const formatTime = (time?: string) => (time ? String(time).replace('T', ' ').substring(0, 16) : '')
const goBack = () => Taro.navigateBack({ delta: 1 })
</script>

<style lang="scss">
.party-detail { min-height: 100vh; background: #f5f5f5; }
.detail-loading { display: flex; align-items: center; justify-content: center; height: 60vh; color: #999; font-size: 28rpx; }
.detail { background: #fff; margin: 16rpx; border-radius: 16rpx; padding: 32rpx; }
.detail__title { font-size: 36rpx; font-weight: 700; }
.detail__content { display: block; font-size: 28rpx; color: #333; line-height: 1.8; margin: 16rpx 0; }
.detail__meta { display: flex; flex-direction: column; gap: 12rpx; font-size: 24rpx; color: #999; margin: 24rpx 0; }
.detail__btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none;
  &[disabled] { background: rgba(79, 70, 229, 0.5); color: rgba(255, 255, 255, 0.8); } }
.detail__btn--leave { background: #fff; color: #ff4d4f; border: 2rpx solid #ff4d4f; }
.detail__state-bar {
  height: 88rpx; border-radius: 44rpx; display: flex; align-items: center; justify-content: center;
  font-size: 28rpx;
  &--ended, &--full { background: #f5f5f5; color: #999; }
}
.detail-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 60vh; gap: 16rpx; }
.detail-empty__text { font-size: 28rpx; color: #999; }
.detail-empty__btn { margin-top: 24rpx; width: 240rpx; height: 72rpx; background: #4f46e5; color: #fff; border-radius: 36rpx; font-size: 28rpx; border: none; }

@media (prefers-color-scheme: dark) {
  .party-detail { background: #121212; }
  .detail { background: #1e1e1e; }
  .detail__title { color: #f5f5f5; }
  .detail__content { color: #ccc; }
  .detail__state-bar { background: #2a2a2a; color: #888; }
}
</style>
