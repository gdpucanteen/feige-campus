<script setup lang="ts">
import { ref, computed } from 'vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const { modelValue } = defineProps<{ modelValue: string }>()
const emit = defineEmits<{
  'update:modelValue': [value: string]
  change: []
}>()

const linkValue = computed({
  get: () => modelValue,
  set: (val: string) => emit('update:modelValue', val),
})

const selectedPreset = ref('')

const linkGroups = [
  {
    label: t('核心页面'),
    items: [
      { label: t('首页'), value: '/pages/index/index' },
      { label: t('搜索'), value: '/pages/search/index' },
      { label: t('发帖'), value: '/pages/publish/index' },
      { label: t('消息'), value: '/pages/message/index' },
      { label: t('我的'), value: '/pages/mine/index' },
      { label: t('登录'), value: '/pages/login/index' },
      { label: t('设置'), value: '/pages/setting/index' },
    ],
  },
  {
    label: t('动态页面'),
    items: [
      { label: t('动态首页'), value: '/pages/dynamic/index?key=home' },
      { label: t('动态活动页'), value: '/pages/dynamic/index?key=activity' },
    ],
  },
  {
    label: t('跑腿业务'),
    items: [
      { label: t('跑腿列表'), value: '/package_errand/pages/errand-list/index' },
      { label: t('发布跑腿'), value: '/package_errand/pages/errand-publish/index' },
    ],
  },
  {
    label: t('二手交易'),
    items: [
      { label: t('二手列表'), value: '/package_trade/pages/secondhand/index' },
      { label: t('发布二手'), value: '/package_trade/pages/secondhand-publish/index' },
    ],
  },
  {
    label: t('组局交友'),
    items: [
      { label: t('组局列表'), value: '/package_trade/pages/party-list/index' },
      { label: t('发布组局'), value: '/package_trade/pages/party-publish/index' },
    ],
  },
  {
    label: t('评分系统'),
    items: [
      { label: t('评分列表'), value: '/package_rating/pages/rating-list/index' },
      { label: t('评分详情'), value: '/package_rating/pages/rating-detail/index' },
    ],
  },
  {
    label: t('AI 功能'),
    items: [
      { label: t('AI 助手'), value: '/package_ai/pages/ai-chat/index' },
      { label: t('RAG 知识库'), value: '/package_ai/pages/rag-chat/index' },
    ],
  },
  {
    label: t('内容详情'),
    items: [
      { label: t('帖子详情'), value: '/pages/content-detail/index?id=' },
      { label: t('板块详情'), value: '/pages/plate-detail/index?id=' },
      { label: t('用户主页'), value: '/pages/user-profile/index?userId=' },
    ],
  },
]

const onPresetChange = (val: string) => {
  linkValue.value = val
  selectedPreset.value = ''
  emit('change')
}
</script>

<template>
  <div class="link-picker">
    <el-input
      v-model="linkValue"
      size="small"
      :placeholder="t('选择或输入页面路径')"
      style="flex: 1"
      @change="emit('change')"
    />
    <el-select
      v-model="selectedPreset"
      size="small"
      :placeholder="t('常用页面')"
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

<style scoped>
.link-picker { display: flex; gap: 4px; align-items: center; }
</style>
