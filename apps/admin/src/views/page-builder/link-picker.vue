<template>
  <div class="link-picker">
    <el-input
      v-model="linkValue"
      size="small"
      placeholder="选择或输入页面路径"
      style="flex: 1"
    />
    <el-select
      v-model="selectedPreset"
      size="small"
      placeholder="常用页面"
      filterable
      style="width: 160px"
      @change="onPresetChange"
    >
      <el-option-group
        v-for="group in linkGroups"
        :key="group.label"
        :label="group.label"
      >
        <el-option
          v-for="link in group.items"
          :key="link.value"
          :label="link.label"
          :value="link.value"
        />
      </el-option-group>
    </el-select>
  </div>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'

const { modelValue } = defineProps<{ modelValue: string }>()
const emit = defineEmits(['update:modelValue'])

const linkValue = computed({
  get: () => modelValue,
  set: (val: string) => emit('update:modelValue', val),
})

const selectedPreset = ref('')

const linkGroups = [
  {
    label: '核心页面',
    items: [
      { label: '首页', value: '/pages/index/index' },
      { label: '搜索', value: '/pages/search/index' },
      { label: '发帖', value: '/pages/publish/index' },
      { label: '消息', value: '/pages/message/index' },
      { label: '我的', value: '/pages/user/index' },
      { label: '登录', value: '/pages/login/index' },
      { label: '设置', value: '/pages/setting/index' },
    ],
  },
  {
    label: '动态页面',
    items: [
      { label: '动态首页', value: '/pages/dynamic/index?key=home' },
      { label: '动态活动页', value: '/pages/dynamic/index?key=activity' },
    ],
  },
  {
    label: '跑腿业务',
    items: [
      { label: '跑腿列表', value: '/package_errand/pages/errand-list/index' },
      { label: '发布跑腿', value: '/package_errand/pages/errand-publish/index' },
    ],
  },
  {
    label: '二手交易',
    items: [
      { label: '二手列表', value: '/package_trade/pages/secondhand/index' },
      { label: '发布二手', value: '/package_trade/pages/secondhand-publish/index' },
    ],
  },
  {
    label: '组局交友',
    items: [
      { label: '组局列表', value: '/package_party/pages/party-list/index' },
      { label: '发布组局', value: '/package_party/pages/party-publish/index' },
    ],
  },
  {
    label: '评分系统',
    items: [
      { label: '评分列表', value: '/package_rating/pages/rating-list/index' },
      { label: '评分详情', value: '/package_rating/pages/rating-detail/index' },
    ],
  },
  {
    label: 'AI 功能',
    items: [
      { label: 'AI 助手', value: '/package_ai/pages/ai-chat/index' },
      { label: 'RAG 知识库', value: '/package_ai/pages/rag-chat/index' },
    ],
  },
  {
    label: '内容详情',
    items: [
      { label: '帖子详情', value: '/pages/content-detail/index?id=' },
      { label: '板块详情', value: '/pages/plate-detail/index?id=' },
      { label: '用户主页', value: '/pages/user-profile/index?userId=' },
    ],
  },
]

const onPresetChange = (val: string) => {
  linkValue.value = val
  selectedPreset.value = ''
}
</script>

<style scoped>
.link-picker { display: flex; gap: 4px; align-items: center; }
</style>
