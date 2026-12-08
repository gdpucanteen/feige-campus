<template>
  <button v-if="campaign" class="market-campaign" @tap="openCampaign">
    <view class="market-campaign__copy">
      <text class="market-campaign__label">{{ t('mini.secondhandCampaign.title') }}</text>
      <text class="market-campaign__title">{{ campaign.title }}</text>
    </view>
    <text class="market-campaign__open">{{ t('mini.secondhandCampaign.open') }} ›</text>
  </button>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import Taro from '@tarojs/taro'
import { useMiniI18n } from '../../i18n'
import { currentIdentityGeneration, onTokensLifecycle } from '../../services/api/client'
import { listSecondhandCampaigns, type SecondhandCampaignHeader } from '../../services/api/secondhand-campaigns'

const { t } = useMiniI18n()
const campaign = ref<SecondhandCampaignHeader>()
let generation = 0
let loadedIdentity = currentIdentityGeneration()
const unsubscribe = onTokensLifecycle(() => {
  if (loadedIdentity !== currentIdentityGeneration()) void load()
})

async function load(): Promise<void> {
  const request = ++generation
  const identity = currentIdentityGeneration()
  if (loadedIdentity !== identity) campaign.value = undefined
  loadedIdentity = identity
  try {
    const rows = await listSecondhandCampaigns()
    if (request === generation && identity === currentIdentityGeneration()) {
      campaign.value = rows.find(row => row.position === 'MARKET_HOME')
    }
  } catch {
    if (request === generation) campaign.value = undefined
  }
}

function openCampaign(): void {
  if (!campaign.value || loadedIdentity !== currentIdentityGeneration()) return
  void Taro.navigateTo({ url: `/v2/pages-trade/secondhand-campaign/index?campaignKey=${encodeURIComponent(campaign.value.key)}` })
}

onMounted(load)
Taro.useDidShow(load)
onUnmounted(() => { generation++; unsubscribe() })
</script>

<style scoped>
.market-campaign { display: flex; gap: 20rpx; align-items: center; justify-content: space-between; width: auto; margin: 0 26rpx 18rpx; padding: 22rpx 26rpx; color: var(--feige-warning); background: var(--feige-warning-bg); border: 0; border-radius: 22rpx; text-align: left; }
.market-campaign::after { border: 0; }
.market-campaign__copy { display: flex; min-width: 0; flex-direction: column; gap: 6rpx; }
.market-campaign__label { font-size: calc(23rpx * var(--feige-font-scale, 1)); }
.market-campaign__title { font-size: calc(33rpx * var(--feige-font-scale, 1)); font-weight: 700; line-height: 1.3; overflow-wrap: anywhere; }
.market-campaign__open { flex: none; font-size: calc(25rpx * var(--feige-font-scale, 1)); }
</style>
