<template>
  <view class="addr-page">
    <CustomNavBar :title="t('收货地址')" show-back />

    <!-- 编辑/新建表单 -->
    <view v-if="editing" class="addr-page__form">
      <input v-model="form.contactName" class="addr-page__form-input" :placeholder="t('收件人姓名')" :maxlength="30" />
      <input v-model="form.contactPhone" class="addr-page__form-input" type="number" :placeholder="t('联系电话')" :maxlength="11" />
      <input v-model="form.address" class="addr-page__form-input" :placeholder="t('宿舍楼/房间号（如：3号楼 502）')" :maxlength="200" />
      <view class="addr-page__form-default t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="form.isDefault = !form.isDefault">
        <text>{{ form.isDefault ? '✓' : '' }} {{ t('设为默认地址') }}</text>
      </view>
      <view class="addr-page__form-actions">
        <button class="addr-page__save" :loading="saving" @tap="handleSave">{{ t('保存') }}</button>
        <button class="addr-page__cancel" @tap="editing = false">{{ t('取消') }}</button>
      </view>
    </view>

    <!-- 列表 -->
    <view v-else>
      <view v-if="loading" class="addr-page__loading">
        <Skeleton :loading="true" type="default" :count="3" />
      </view>
      <view v-else-if="list.length === 0" class="addr-page__empty">
        <view class="medal"><view class="fi fi--xl fi-inbox" /></view>
        <text class="addr-page__empty-text">{{ t('还没有收货地址，添加一个吧') }}</text>
      </view>
      <view v-else class="addr-page__list">
        <view v-for="item in list" :key="item.id" class="addr-page__card">
          <view class="addr-page__card-body t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="editing = true; form = { id: item.id, contactName: item.contactName, contactPhone: item.contactPhone, address: item.address, isDefault: item.isDefault === 1 }; editing = true">
            <view class="addr-page__card-top">
              <text class="addr-page__card-name">{{ item.contactName }}</text>
              <text class="addr-page__card-phone">{{ item.contactPhone }}</text>
              <text v-if="item.isDefault === 1" class="addr-page__card-def">{{ t('默认') }}</text>
            </view>
            <text class="addr-page__card-addr">{{ item.address }}</text>
          </view>
          <view class="addr-page__card-actions">
            <text
              v-if="item.isDefault !== 1"
              class="addr-page__card-action t-press"
              hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleSetDefault(item)">{{ t('设为默认') }}</text>
            <text class="addr-page__card-action addr-page__card-action--danger t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap.stop="handleDelete(item)">{{ t('删除') }}</text>
          </view>
        </view>
      </view>
      <view v-if="!editing" class="addr-page__add-wrap">
        <button class="addr-page__add" @tap="startCreate">＋ {{ t('新建地址') }}</button>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import Taro, { useDidShow } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import Skeleton from '@/components/Skeleton.vue'
import { addressApi } from '@/services/api/address'
import type { UserAddressItem } from '@/services/api/address'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const auth = useAuthStore()
const loading = ref(true)
const list = ref<UserAddressItem[]>([])
const editing = ref(false)
const saving = ref(false)
const form = ref({ id: '', contactName: '', contactPhone: '', address: '', isDefault: false })

useDidShow(() => {
  if (!auth.isAuthenticated) {
    Taro.showToast({ title: t('请先登录'), icon: 'none' })
    setTimeout(() => Taro.navigateBack(), 800)
    return
  }
  loadList()
})

const loadList = async () => {
  loading.value = true
  try {
    list.value = (await addressApi.list()) || []
  } catch {
    Taro.showToast({ title: t('加载失败'), icon: 'none' })
  } finally {
    loading.value = false
  }
}

const startCreate = () => {
  form.value = { id: '', contactName: '', contactPhone: '', address: '', isDefault: list.value.length === 0 }
  editing.value = true
}

const handleSave = async () => {
  if (!form.value.contactName.trim()) { Taro.showToast({ title: t('请输入收件人'), icon: 'none' }); return }
  if (!/^1[3-9]\d{9}$/.test(form.value.contactPhone.trim())) { Taro.showToast({ title: t('手机号格式不正确'), icon: 'none' }); return }
  if (!form.value.address.trim()) { Taro.showToast({ title: t('请输入地址'), icon: 'none' }); return }
  saving.value = true
  try {
    if (form.value.id) {
      await addressApi.update(form.value.id, {
        contactName: form.value.contactName.trim(),
        contactPhone: form.value.contactPhone.trim(),
        address: form.value.address.trim(),
      })
    } else {
      await addressApi.create({
        contactName: form.value.contactName.trim(),
        contactPhone: form.value.contactPhone.trim(),
        address: form.value.address.trim(),
        isDefault: form.value.isDefault,
      })
    }
    editing.value = false
    loadList()
    Taro.showToast({ title: t('已保存'), icon: 'success', duration: 800 })
  } catch (e) {
    Taro.showToast({ title: (e as Error)?.message || t('保存失败'), icon: 'none' })
  } finally {
    saving.value = false
  }
}

const handleSetDefault = async (item: UserAddressItem) => {
  try {
    await addressApi.setDefault(item.id)
    loadList()
  } catch {
    Taro.showToast({ title: t('操作失败'), icon: 'none' })
  }
}

const handleDelete = (item: UserAddressItem) => {
  Taro.showModal({
    title: t('删除地址'),
    content: t('确定删除该地址吗？'),
    success: async (res) => {
      if (!res.confirm) return
      try {
        await addressApi.remove(item.id)
        loadList()
      } catch {
        Taro.showToast({ title: t('操作失败'), icon: 'none' })
      }
    },
  })
}
</script>

<style lang="scss">
.addr-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 140rpx; }

.addr-page__form { padding: 16rpx 24rpx; }
.addr-page__form-input { width: 100%; height: 80rpx; background: var(--bg-card); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-28); margin-bottom: 16rpx; box-sizing: border-box; }
.addr-page__form-default { padding: 8rpx 4rpx 16rpx; font-size: var(--fs-26); color: var(--accent); }
.addr-page__form-actions { display: flex; gap: 16rpx; }
.addr-page__save { flex: 1; height: 80rpx; line-height: 80rpx; background: var(--accent); color: #fff; border-radius: 40rpx; font-size: var(--fs-28); border: none; }
.addr-page__cancel { flex: 1; height: 80rpx; line-height: 80rpx; background: var(--bg-card); color: var(--text-secondary); border-radius: 40rpx; font-size: var(--fs-28); border: none; }

.addr-page__list { padding: 8rpx 24rpx; }
.addr-page__card { background: var(--bg-card); border-radius: 16rpx; padding: 24rpx; margin-bottom: 12rpx; }
.addr-page__card-body { display: flex; flex-direction: column; gap: 8rpx; }
.addr-page__card-top { display: flex; align-items: center; gap: 16rpx; }
.addr-page__card-name { font-size: var(--fs-30); font-weight: 600; color: var(--text-primary); }
.addr-page__card-phone { font-size: var(--fs-26); color: var(--text-secondary); }
.addr-page__card-def { font-size: var(--fs-20); color: var(--accent); background: var(--accent-bg); border-radius: 6rpx; padding: 2rpx 12rpx; }
.addr-page__card-addr { font-size: var(--fs-24); color: var(--text-secondary); }
.addr-page__card-actions { display: flex; justify-content: flex-end; gap: 24rpx; margin-top: 12rpx; }
.addr-page__card-action { font-size: var(--fs-24); color: var(--accent); }
.addr-page__card-action--danger { color: var(--danger); }

.addr-page__add-wrap { padding: 16rpx 24rpx; }
.addr-page__add { width: 100%; height: 88rpx; line-height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-30); border: none; }

.addr-page__loading { padding: 16rpx; }
.addr-page__empty { display: flex; flex-direction: column; align-items: center; padding: 120rpx 0; }
.addr-page__empty-text { font-size: var(--fs-26); color: var(--text-tertiary); margin-top: 16rpx; }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
