<template>
  <view class="listing-disclosure">
    <text class="listing-disclosure__heading">{{ t('mini.listingPublish.disclosureTitle') }}</text>
    <text v-if="!disclosure?.fields.length">{{ t('mini.listingPublish.disclosureAbsent') }}</text>
    <view v-for="field in disclosure?.fields ?? []" :key="field.code" class="listing-disclosure__field">
      <text>{{ field.label }}{{ field.displayValue ? ' · ' + field.displayValue : '' }}</text>
      <text v-for="position in field.photoPositions" :key="position" class="listing-disclosure__photo">
        {{ t('mini.listingPublish.disclosurePhotoPosition', { position: position + 1 }) }}
      </text>
    </view>
  </view>
</template>

<script setup lang="ts">
import type { components } from '@api-schema'
import { useMiniI18n } from '../../i18n'

defineProps<{ disclosure?: components['schemas']['SecondhandListingDisclosure'] }>()

const { t } = useMiniI18n()
</script>

<style scoped>
.listing-disclosure {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
  margin-top: 12rpx;
}

.listing-disclosure__heading {
  font-weight: 600;
}

.listing-disclosure__field {
  overflow-wrap: anywhere;
}

.listing-disclosure__photo {
  margin-left: 12rpx;
}
</style>
