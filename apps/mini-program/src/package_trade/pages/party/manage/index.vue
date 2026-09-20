<template>
  <view class="manage-page">
    <CustomNavBar :title="t('组局管理')" show-back />
    <!-- 搜索框 -->
    <view class="search-bar">
      <input v-model="searchKey" class="search-input" :placeholder="t('搜索昵称')" @confirm="loadData" />
      <text class="search-btn t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="loadData">{{ t('搜索') }}</text>
    </view>

    <!-- 操作按钮 -->
    <view class="action-bar">
      <text class="action-text">{{ t('已报名') }} {{ appliedCount }} {{ t('人') }}</text>
      <text class="action-text">{{ t('已确认') }} {{ confirmedCount }} {{ t('人') }}</text>
      <!-- BUG-8修复: 后端 updatePartyStatus 仅做状态 CAS（0=关闭），无删除语义，文案改为"关闭组局" -->
      <view class="delete-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleCloseParty">{{ t('关闭组局') }}</view>
    </view>

    <!-- 参加人员列表 -->
    <scroll-view scroll-y class="list-scroll" @scrolltolower="loadMore">
      <view v-for="item in filteredList" :key="item.id" class="member-card">
        <image :src="item.headimgUrl || defaultAvatar" class="member-avatar" mode="aspectFill" />
        <view class="member-info">
          <text class="member-name">{{ item.nickName || t('用户') + item.userId }}</text>
          <text class="member-time">{{ t('报名时间') }} {{ formatTime(item.joinTime) }}</text>
        </view>
        <view class="member-actions">
          <view v-if="item.state === 1" class="confirm-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleApprove(item)">{{ t('确认') }}</view>
          <text v-if="item.state === 2" class="confirmed-text">{{ t('已确认') }}</text>
          <view class="kick-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="handleReject(item)">{{ t('踢出') }}</view>
        </view>
      </view>
      <view v-if="list.length === 0" class="empty"><text>{{ t('暂无报名人员') }}</text></view>
      <view v-if="loading" class="loading-text"><text>{{ t('加载中...') }}</text></view>
      <view v-else-if="!hasMore && list.length > 0" class="loading-text"><text>{{ t('没有更多了') }}</text></view>
    </scroll-view>
  </view>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import Taro, { useLoad, usePullDownRefresh } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { partyApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
// PM-social P1-6(BUG-17) 收尾: 后端 GET /{id}/applicants 已联 user 表返回 PartyApplicantVO
// （id/partyId/userId/schoolId/joinTime/state/nickName/headimgUrl/sex），此处字段名与后端 record
// 组件逐一对应。注销/封禁/缺失用户由后端降级为"已注销用户"/"账号已封禁"（头像置空），
// 前端仅在字段缺失时兜底"用户+裸ID"。
interface ApplicantItem {
  id?: string | number
  userId: string
  nickName?: string
  headimgUrl?: string
  /** 1=男 2=女（降级显示时为空） */
  sex?: number
  state?: number
  joinTime: string
}

const defaultAvatar = 'https://ui-avatars.com/api/?background=e0e0e0&color=999&name=U'
const id = ref('')
const searchKey = ref('')
const list = ref<ApplicantItem[]>([])
const loading = ref(false)
const hasMore = ref(true)

const filteredList = computed(() => {
  if (!searchKey.value) return list.value
  return list.value.filter(item =>
    (item.nickName || '').includes(searchKey.value) || (item.userId || '').includes(searchKey.value)
  )
})

const appliedCount = computed(() => list.value.length)
const confirmedCount = computed(() => list.value.filter(i => i.state === 2).length)

useLoad((options) => {
  id.value = options?.id || ''
  if (id.value) loadData()
})

usePullDownRefresh(() => { loadData() })

const loadData = async () => {
  if (!id.value) return
  loading.value = true
  try {
    const res = await partyApi.applicants(id.value)
    list.value = (res as ApplicantItem[]) || []
    hasMore.value = false
  } catch { Taro.showToast({ title: t('加载失败'), icon: 'none' }) }
  finally { loading.value = false; Taro.stopPullDownRefresh() }
}

const loadMore = () => { /* applicants returns full list */ }

const handleApprove = async (item: ApplicantItem) => {
  try {
    await partyApi.approve(id.value, item.userId)
    Taro.showToast({ title: t('已确认'), icon: 'success' })
    item.state = 2
  } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
}

const handleReject = async (item: ApplicantItem) => {
  Taro.showModal({
    title: t('确认踢出?'),
    content: `确定要踢出 ${item.nickName || t('该用户')} 吗?`,
    success: async (res) => {
      if (res.confirm) {
        try {
          await partyApi.reject(id.value, item.userId)
          Taro.showToast({ title: t('已踢出'), icon: 'success' })
          loadData()
        } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
      }
    }
  })
}

// BUG-8修复: 后端无删除端点，updateStatus(id,0) 实为关闭/下架（大厅只展示 status=1），
// 文案如实描述，避免"不可恢复删除"的假成功预期
const handleCloseParty = () => {
  Taro.showModal({
    title: t('关闭组局?'),
    content: t('关闭后组局将从大厅下架，报名人员将无法再加入。确定关闭吗?'),
    success: async (res) => {
      if (res.confirm) {
        try {
          await partyApi.updateStatus(id.value, 0)
          Taro.showToast({ title: t('已关闭'), icon: 'success' })
          setTimeout(() => Taro.navigateBack(), 1000)
        } catch { Taro.showToast({ title: t('操作失败'), icon: 'none' }) }
      }
    }
  })
}

const formatTime = (t: string) => {
  if (!t) return ''
  return t.replace('T', ' ').substring(0, 16)
}
</script>

<style lang="scss">
.manage-page { min-height: 100vh; background: var(--bg-primary); }
.search-bar {
  display: flex; align-items: center; padding: 16rpx 24rpx; background: var(--bg-card);
  border-bottom: 1rpx solid var(--border-light);
}
.search-input {
  flex: 1; height: 64rpx; background: var(--bg-primary); border-radius: 32rpx;
  padding: 0 24rpx; font-size: var(--fs-28);
}
.search-btn { margin-left: 16rpx; color: var(--accent); font-size: var(--fs-28); padding: 8rpx 16rpx; }

.action-bar {
  display: flex; align-items: center; justify-content: flex-end; gap: 24rpx;
  padding: 16rpx 24rpx;
}
.action-text { font-size: var(--fs-24); color: var(--text-secondary); }
.delete-btn {
  background: var(--warning-bg); color: var(--price); font-size: var(--fs-24);
  padding: 8rpx 20rpx; border-radius: 8rpx;
}

.list-scroll { height: calc(100vh - 280rpx); }
.member-card {
  display: flex; align-items: center; background: var(--bg-card); border-radius: 16rpx;
  padding: 24rpx; margin: 12rpx 16rpx;
}
.member-avatar { width: 100rpx; height: 100rpx; border-radius: 50%; background: var(--border-light); }
.member-info { flex: 1; margin-left: 20rpx; }
.member-name { font-size: var(--fs-28); font-weight: 600; color: var(--text-primary); display: block; }
.member-time { font-size: var(--fs-24); color: var(--text-tertiary); margin-top: 8rpx; display: block; }
.member-actions { display: flex; align-items: center; gap: 12rpx; }
.confirm-btn {
  background: var(--accent); color: #fff; font-size: var(--fs-24);
  padding: 8rpx 20rpx; border-radius: 8rpx;
}
.confirmed-text { font-size: var(--fs-24); color: var(--success); padding: 8rpx 20rpx; }
.kick-btn {
  background: var(--warning-bg); color: var(--price); font-size: var(--fs-24);
  padding: 8rpx 20rpx; border-radius: 8rpx;
}

.empty { text-align: center; padding: 120rpx; color: var(--text-disabled); font-size: var(--fs-28); }
.loading-text { text-align: center; padding: 32rpx; color: var(--text-disabled); font-size: var(--fs-24); }
</style>
