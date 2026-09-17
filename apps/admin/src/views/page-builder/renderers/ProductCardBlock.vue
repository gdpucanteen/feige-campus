<template>
  <div>
    <div :style="gridStyle">
      <div
        v-for="(item, i) in parsedProducts"
        :key="i"
        :style="cardStyle"
      >
        <div :style="imageStyle">
          <img
            v-if="item.image"
            :src="item.image"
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
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { TableRecord } from '@/api'
import { toNumber, parseJson } from './shared'

const props = defineProps<{ data: TableRecord; preview?: boolean }>()

const parsedProducts = computed(() => parseJson(props.data.products))
const gridStyle = computed(() => ({
  display: 'grid',
  gridTemplateColumns: `repeat(${toNumber(props.data.columns, 2)}, 1fr)`,
  gap: '8px',
}))
const cardStyle = {
  background: '#fff',
  borderRadius: '8px',
  overflow: 'hidden',
  boxShadow: '0 1px 4px rgba(0,0,0,0.06)',
}
const imageStyle = {
  height: '120px',
  background: '#f5f5f5',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  fontSize: '24px',
  color: '#ccc',
}
</script>
