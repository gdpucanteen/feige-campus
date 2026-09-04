<template>
  <!-- 帖子列表 -->
  <div
    v-if="type === 'post-list'"
    style="padding:8px"
  >
    <div style="display:flex;gap:8px;flex-direction:column">
      <div
        v-for="i in 3"
        :key="i"
        :style="postCardStyle"
      >
        <div
          v-if="data.showAuthor"
          style="display:flex;align-items:center;gap:8px;margin-bottom:8px"
        >
          <div style="width:28px;height:28px;border-radius:50%;background:#4f46e5;display:flex;align-items:center;justify-content:center;color:#fff;font-size:12px">
            U
          </div>
          <span style="font-size:13px;color:#666">{{ t('用户') }}{{ i }}</span>
        </div>
        <div style="display:flex;gap:8px">
          <div style="flex:1">
            <div style="font-size:14px;font-weight:600;margin-bottom:4px">
              {{ t('示例帖子标题') }} {{ i }}
            </div>
            <div style="font-size:12px;color:#999;line-height:1.5">
              {{ t('这是帖子的摘要内容，支持多行文字展示...') }}
            </div>
          </div>
          <div
            v-if="data.showImage"
            style="width:60px;height:60px;border-radius:6px;background:#f0f0f0;display:flex;align-items:center;justify-content:center;font-size:20px"
          >
            🖼️
          </div>
        </div>
        <div
          v-if="data.showStats"
          style="font-size:12px;color:#999;margin-top:8px;display:flex;gap:12px"
        >
          <span>👍 {{ i * 3 }}</span><span>💬 {{ i * 2 }}</span><span>👁 {{ i * 10 }}</span>
        </div>
      </div>
    </div>
  </div>

  <!-- 商品卡片 -->
  <div v-else-if="type === 'product-card'">
    <div :style="productGridStyle">
      <div
        v-for="(item, i) in parsedProducts"
        :key="i"
        :style="{ background: '#fff', borderRadius: '8px', overflow: 'hidden', boxShadow: '0 1px 4px rgba(0,0,0,0.06)' }"
      >
        <div style="height:120px;background:#f5f5f5;display:flex;align-items:center;justify-content:center;font-size:24px;color:#ccc">
          <img
            v-if="item.image"
            :src="String(item.image)"
            style="width:100%;height:100%;object-fit:cover"
            loading="lazy"
          >
          <span v-else>📦</span>
        </div>
        <div style="padding:8px">
          <div style="font-size:13px;font-weight:600;overflow:hidden;textOverflow:ellipsis;whiteSpace:nowrap">
            {{ item.title }}
          </div>
          <div style="display:flex;align-items:center;justify-content:space-between;margin-top:4px">
            <span
              v-if="data.showPrice"
              style="font-size:15px;color:#ff4d4f;font-weight:bold"
            >¥{{ item.price }}</span>
            <el-tag
              v-if="data.showTag && item.tag"
              size="small"
              type="danger"
            >
              {{ item.tag }}
            </el-tag>
          </div>
        </div>
      </div>
    </div>
  </div>

  <!-- 排行榜 -->
  <div
    v-else-if="type === 'ranking'"
    :style="rankingStyle"
  >
    <div style="padding:12px 16px;font-size:16px;font-weight:600;border-bottom:1px solid #f5f5f5">
      {{ data.title }}
    </div>
    <div
      v-for="i in rankingLimit"
      :key="i"
      style="display:flex;align-items:center;gap:12px;padding:10px 16px"
    >
      <span :style="{ width:'24px', textAlign:'center', fontSize:'16px', fontWeight:'bold', color: i<=3 ? ['#ff4d4f','#fa8c16','#faad14'][i-1] : '#ccc' }">{{ i }}</span>
      <div
        v-if="data.showAvatar"
        :style="{ width:'32px',height:'32px',borderRadius:'50%',background:'#4f46e5',display:'flex',alignItems:'center',justifyContent:'center',color:'#fff',fontSize:'13px' }"
      >
        U{{ i }}
      </div>
      <span style="flex:1;font-size:14px">{{ t('用户') }}{{ i }}</span>
      <span
        v-if="data.showScore"
        style="font-size:13px;color:#4f46e5;font-weight:600"
      >{{ 1000 - i * 50 }}{{ t('分') }}</span>
    </div>
  </div>

  <!-- 步骤指引 -->
  <div
    v-else-if="type === 'step-guide'"
    :style="stepGuideStyle"
  >
    <div
      v-for="(step, i) in parsedSteps"
      :key="i"
      style="display:flex;gap:12px;padding:12px 16px;position:relative"
    >
      <div :style="stepCircleStyle(i)">
        <span v-if="!step.icon">{{ i + 1 }}</span>
        <span
          v-else
          style="font-size:16px"
        >{{ step.icon }}</span>
      </div>
      <div style="flex:1">
        <div style="font-size:14px;font-weight:600">
          {{ step.title }}
        </div>
        <div style="font-size:12px;color:#999;margin-top:2px">
          {{ step.desc }}
        </div>
      </div>
      <div
        v-if="i < parsedSteps.length - 1"
        :style="stepLineStyle"
      />
    </div>
  </div>

  <!-- 数据统计 -->
  <div
    v-else-if="type === 'data-stats'"
    :style="dataStatsStyle"
  >
    <div
      v-for="(stat, i) in parsedStats"
      :key="i"
      style="text-align:center;padding:12px"
    >
      <div style="font-size:24px">
        {{ stat.icon }}
      </div>
      <div style="font-size:20px;font-weight:bold;color:#4f46e5;margin-top:4px">
        {{ stat.value }}<span style="font-size:12px;color:#999;font-weight:normal;margin-left:2px">{{ stat.unit }}</span>
      </div>
      <div style="font-size:12px;color:#999;margin-top:2px">
        {{ stat.label }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { computed, type CSSProperties } from 'vue'
import { parseJson, type BlockProps } from './shared'

const { t } = useI18n()
const { type, data } = defineProps<{
  type: string
  data: BlockProps
}>()

const parsedProducts = computed(() => parseJson(data.products))
const parsedSteps = computed(() => parseJson(data.steps))
const parsedStats = computed(() => parseJson(data.stats))

// 修复 A1: 运算符优先级BUG — 原代码 (data.limit||10 > 5 ? 5 : data.limit) 因优先级错误
// 实际执行为 data.limit || (10 > 5 ? 5 : data.limit)，导致 limit 为 truthy 时始终返回 limit
const rankingLimit = computed(() => {
  const limit = Number(data.limit || 10)
  return limit > 5 ? 5 : limit
})

const postCardStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor && data.bgColor !== 'transparent' ? data.bgColor : '#fff'),
  borderRadius: '8px',
  padding: '12px',
  boxShadow: '0 1px 4px rgba(0,0,0,0.04)',
}))

const productGridStyle = computed<CSSProperties>(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${data.columns || 2}, 1fr)`,
  gap: '8px',
}))

const rankingStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#fff'),
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
}))

const stepGuideStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#fff'),
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
}))

const stepCircleStyle = (_index: number): CSSProperties => ({
  width: '32px',
  height: '32px',
  borderRadius: '50%',
  background: String(data.activeColor || '#4f46e5'),
  color: '#fff',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '14px',
  fontWeight: 'bold',
  flexShrink: 0,
})

const stepLineStyle = computed<CSSProperties>(() => ({
  position: 'absolute',
  left: '32px',
  top: '44px',
  bottom: '-12px',
  width: '2px',
  background: String(data.activeColor || '#4f46e5'),
  opacity: 0.2,
}))

const dataStatsStyle = computed<CSSProperties>(() => ({
  background: String(data.bgColor || '#fff'),
  borderRadius: (Number(data.borderRadius) || 12) + 'px',
  display: 'grid',
  gridTemplateColumns: `repeat(${data.columns || 3}, 1fr)`,
}))
</script>
