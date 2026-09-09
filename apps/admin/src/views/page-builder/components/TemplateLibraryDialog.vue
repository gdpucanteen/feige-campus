<template>
  <el-dialog
    :model-value="visible"
    :title="t('模板库')"
    width="640px"
    @update:model-value="(v: boolean) => { if (!v) $emit('close') }"
  >
    <el-tabs v-model="activeTab">
      <el-tab-pane
        :label="t('系统模板')"
        name="system"
      >
        <div class="template-grid">
          <div
            v-for="tpl in systemTemplates"
            :key="tpl.name"
            class="template-card"
            @click="$emit('apply-system-template', tpl)"
          >
            <el-icon size="32">
              <component :is="tpl.icon" />
            </el-icon>
            <span>{{ tpl.name }}</span>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane
        :label="`${t('我的模板')}（${userTemplates.length}）`"
        name="mine"
      >
        <div class="save-template-row">
          <el-input
            v-model="templateName"
            :placeholder="t('输入模板名称，保存当前页面为模板')"
            size="small"
            maxlength="30"
            style="flex: 1"
          />
          <el-button
            type="primary"
            size="small"
            :disabled="templateName.trim().length === 0"
            @click="handleSaveAsTemplate"
          >{{ t('存为模板') }}</el-button>
        </div>
        <div
          v-if="userTemplates.length === 0"
          class="template-empty"
        >
          {{ t('还没有自定义模板。编辑好页面后，在上方输入名称即可保存为模板。') }}
        </div>
        <div
          v-else
          class="user-template-list"
        >
          <div
            v-for="tpl in userTemplates"
            :key="tpl.id"
            class="user-template-item"
          >
            <div class="user-template-info">
              <span class="user-template-name">{{ tpl.name }}</span>
              <span class="user-template-time">{{ formatTime(tpl.createdAt) }}</span>
            </div>
            <div class="user-template-actions">
              <el-button
                size="small"
                type="primary"
                text
                @click="$emit('apply-user-template', tpl)"
              >{{ t('应用') }}</el-button>
              <el-button
                size="small"
                type="danger"
                text
                @click="$emit('remove-user-template', tpl.id)"
              >{{ t('删除') }}</el-button>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane
        :label="t('导入 / 导出')"
        name="io"
      >
        <div class="io-section">
          <p class="io-desc">{{ t('导出当前页面为 JSON 文件，或导入 JSON 文件（导入前会做 schema 校验）。') }}</p>
          <div class="io-actions">
            <el-button
              size="small"
              @click="$emit('export-json')"
            >{{ t('导出当前页面 JSON') }}</el-button>
            <el-upload
              :show-file-list="false"
              :auto-upload="false"
              accept=".json,application/json"
              :on-change="handleFileChange"
            >
              <el-button size="small">
                {{ t('导入 JSON 文件') }}
              </el-button>
            </el-upload>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { pageTemplates } from '../registry'
import type { UserPageTemplate } from '../composables/usePageTemplates'
import type { BlockData } from '@/api'

const { t } = useI18n()

defineProps<{
  visible: boolean
  blocks: BlockData[]
  userTemplates: UserPageTemplate[]
}>()

const emit = defineEmits<{
  close: []
  'apply-system-template': [tpl: { name: string; blocks: () => (BlockData | null)[] }]
  'apply-user-template': [tpl: UserPageTemplate]
  'remove-user-template': [id: string]
  'save-as-template': [name: string]
  'export-json': []
  'import-json': [text: string]
}>()

const activeTab = ref('system')
const templateName = ref('')

const systemTemplates = pageTemplates

const handleSaveAsTemplate = () => {
  const name = templateName.value.trim()
  if (!name) return
  emit('save-as-template', name)
  templateName.value = ''
}

const formatTime = (ts: number) => {
  try {
    const d = new Date(ts)
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  } catch {
    return ''
  }
}

/** el-upload 关闭自动上传，读取文件文本后交给父级走统一校验导入 */
const handleFileChange = (file: { raw?: File }) => {
  const raw = file.raw
  if (!raw) return
  const reader = new FileReader()
  reader.onload = () => emit('import-json', String(reader.result || ''))
  reader.onerror = () => emit('import-json', '')
  reader.readAsText(raw)
}
</script>

<style scoped>
.template-grid { display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px; }
.template-card {
  display: flex; flex-direction: column; align-items: center; gap: 8px;
  padding: 24px 16px; border: 2px solid #ebeef5; border-radius: 12px;
  cursor: pointer; transition: all 0.2s;
}
.template-card:hover { border-color: #4f46e5; background: #f5f3ff; transform: translateY(-2px); box-shadow: 0 4px 12px rgba(79, 70, 229, 0.15); }
.template-card span { font-size: 14px; font-weight: 500; }
.save-template-row { display: flex; gap: 8px; margin-bottom: 12px; }
.template-empty { text-align: center; color: #c0c4cc; padding: 32px 0; font-size: 13px; }
.user-template-list { display: flex; flex-direction: column; gap: 8px; }
.user-template-item {
  display: flex; align-items: center; justify-content: space-between;
  padding: 10px 12px; border: 1px solid #ebeef5; border-radius: 8px;
}
.user-template-info { display: flex; flex-direction: column; gap: 2px; }
.user-template-name { font-size: 14px; font-weight: 600; color: #303133; }
.user-template-time { font-size: 11px; color: #c0c4cc; }
.user-template-actions { display: flex; }
.io-section { padding: 8px 0; }
.io-desc { font-size: 13px; color: #606266; margin: 0 0 12px; }
.io-actions { display: flex; gap: 12px; align-items: center; }
</style>
