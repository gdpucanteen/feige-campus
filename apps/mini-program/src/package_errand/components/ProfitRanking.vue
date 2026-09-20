<template>
  <view class="ranking-card">
    <view class="ranking-card__title">
      <text>{{ t('收益排行榜') }}</text>
      <text class="ranking-card__subtitle">{{ t('近30天') }}</text>
    </view>
    <view class="ranking-card__header">
      <text class="ranking-card__col ranking-card__col--rank">{{ t('排名') }}</text>
      <text class="ranking-card__col ranking-card__col--user">{{ t('用户') }}</text>
      <text class="ranking-card__col ranking-card__col--amount">{{ t('累计收益') }}</text>
    </view>
    <view
      v-for="(user, index) in rankingList"
      :key="index"
      class="ranking-card__row"
    >
      <view class="ranking-card__col ranking-card__col--rank">
        <text v-if="index < 3" class="ranking-card__medal">{{ ['🥇', '🥈', '🥉'][index] }}</text>
        <text v-else class="ranking-card__rank-num">{{ index + 1 }}</text>
      </view>
      <view class="ranking-card__col ranking-card__col--user">
        <image
          v-if="user.headimgUrl"
          class="ranking-card__avatar"
          :src="user.headimgUrl"
          mode="aspectFill"
        />
        <view v-else class="ranking-card__avatar ranking-card__avatar--placeholder">
          <text>{{ (user.nickName || 'U')[0] }}</text>
        </view>
        <text class="ranking-card__name">{{ user.nickName || t('匿名用户') }}</text>
      </view>
      <text class="ranking-card__col ranking-card__col--amount ranking-card__amount">
        {{ user.totalProfit }} 元
      </text>
    </view>
    <view v-if="rankingList.length === 0" class="ranking-card__empty">
      <text>{{ t('暂无排行数据') }}</text>
    </view>
  </view>
</template>

<script setup lang="ts">import { useI18n } from 'vue-i18n'
const { t } = useI18n()

// 收益排行榜组件 — 从 my-center 页面拆分（中期6: 大页面组件化）
export type RankingUser = { nickName?: string; headimgUrl?: string; totalProfit?: string | number }
defineProps<{ rankingList: RankingUser[] }>()
</script>

<style lang="scss">
.ranking-card {
  background: var(--bg-card);
  margin: 16rpx;
  border-radius: 16rpx;
  padding: 24rpx;

  &__title {
    display: flex;
    justify-content: space-between;
    align-items: center;
    margin-bottom: 20rpx;
  }

  &__subtitle {
    font-size: var(--fs-22);
    color: var(--text-disabled);
  }

  &__header {
    display: flex;
    padding: 12rpx 0;
    border-bottom: var(--hairline) solid var(--border-light);
    font-size: var(--fs-22);
    color: var(--text-tertiary);
  }

  &__row {
    display: flex;
    align-items: center;
    padding: 16rpx 0;
    border-bottom: var(--hairline) solid var(--border-light);
  }

  &__col {
    display: flex;
    align-items: center;

    &--rank { width: 20%; justify-content: center; }
    &--user { width: 50%; gap: 12rpx; }
    &--amount { width: 30%; justify-content: flex-end; }
  }

  &__medal {
    font-size: var(--fs-36);
  }

  &__rank-num {
    font-size: var(--fs-32);
    font-weight: 600;
    color: var(--text-tertiary);
  }

  &__avatar {
    width: 56rpx;
    height: 56rpx;
    border-radius: 50%;
    background: var(--border-light);

    &--placeholder {
      display: flex;
      align-items: center;
      justify-content: center;
      font-size: var(--fs-24);
      font-weight: 600;
      color: #fff;
      background: linear-gradient(135deg, var(--accent), var(--secondary));
    }
  }

  &__name {
    font-size: var(--fs-26);
    color: var(--text-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__amount {
    font-size: var(--fs-26);
    font-weight: 600;
    color: var(--warning);
  }

  &__empty {
    text-align: center;
    padding: 48rpx;
    font-size: var(--fs-26);
    color: var(--text-disabled);
  }
}

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
