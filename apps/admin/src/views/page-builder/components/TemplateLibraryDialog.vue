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
          >{{ t('存为本地模板') }}</el-button>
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
        :label="t('云端模板')"
        name="cloud"
        lazy
      >
        <div class="cloud-save-row">
          <el-input
            v-model="cloudName"
            :placeholder="t('输入模板名称，保存当前页面到云端模板库')"
            size="small"
            maxlength="60"
            style="flex: 1"
          />
          <el-input
            v-model="cloudDescription"
            :placeholder="t('描述（可选）')"
            size="small"
            maxlength="255"
            style="flex: 1"
          />
          <el-button
            type="primary"
            size="small"
            :loading="cloudSaving"
            :disabled="cloudName.trim().length === 0"
            @click="handleSaveAsCloudTemplate"
          >{{ t('保存到云端') }}</el-button>
        </div>
        <div class="cloud-toolbar">
          <el-input
            v-model="cloudKeyword"
            :placeholder="t('搜索模板名称 / 描述')"
            size="small"
            clearable
            style="width: 200px"
            @change="$emit('search-cloud-templates', cloudKeyword)"
          />
          <el-button
            size="small"
            text
            :loading="cloudLoading"
            @click="$emit('refresh-cloud-templates', cloudKeyword)"
          >{{ t('刷新') }}</el-button>
        </div>
        <div
          v-if="cloudLoading"
          class="template-empty"
        >
          {{ t('加载中…') }}
        </div>
        <div
          v-else-if="cloudTemplates.length === 0"
          class="template-empty"
        >
          {{ t('暂无云端模板。编辑好页面后，在上方输入名称即可保存到云端，本校与平台共享。') }}
        </div>
        <div
          v-else
          class="user-template-list"
        >
          <div
            v-for="tpl in cloudTemplates"
            :key="tpl.id"
            class="user-template-item"
          >
            <div class="user-template-info">
              <span class="user-template-name">
                {{ tpl.name }}
                <el-tag
                  v-if="tpl.isOfficial === 1"
                  size="small"
                  type="warning"
                >{{ t('官方') }}</el-tag>
                <el-tag
                  v-else-if="isMine(tpl)"
                  size="small"
                  type="info"
                >{{ t('我的') }}</el-tag>
              </span>
              <span
                v-if="tpl.description"
                class="user-template-desc"
              >{{ tpl.description }}</span>
            </div>
            <div class="user-template-actions">
              <el-button
                size="small"
                type="primary"
                text
                @click="$emit('apply-cloud-template', tpl)"
              >{{ t('应用') }}</el-button>
              <el-button
                v-if="isMine(tpl)"
                size="small"
                type="danger"
                text
                @click="$emit('remove-cloud-template', tpl.id)"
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
import { ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { pageTemplates } from '../registry'
import type { UserPageTemplate } from '../composables/usePageTemplates'
import type { BlockData } from '@/api'
import type { PageBuilderTemplate } from '@/api/types'

const { t } = useI18n()

const props = defineProps<{
  visible: boolean
  blocks: BlockData[]
  userTemplates: UserPageTemplate[]
  /** 云端模板（官方 + 本校 + 我的） */
  cloudTemplates: PageBuilderTemplate[]
  cloudLoading: boolean
  /** 体验性预判"我的"（权限以后端裁决为准） */
  isMine: (tpl: PageBuilderTemplate) => boolean
  /** 保存到云端请求进行中（父级异步锁按钮） */
  cloudSaving: boolean
}>()

const emit = defineEmits<{
  close: []
  'apply-system-template': [tpl: { name: string; blocks: () => (BlockData | null)[] }]
  'apply-user-template': [tpl: UserPageTemplate]
  'remove-user-template': [id: string]
  'save-as-template': [name: string]
  'apply-cloud-template': [tpl: PageBuilderTemplate]
  'remove-cloud-template': [id: string]
  'save-as-cloud-template': [payload: { name: string; description?: string }]
  'refresh-cloud-templates': [keyword?: string]
  'search-cloud-templates': [keyword?: string]
  'export-json': []
  'import-json': [text: string]
}>()

const activeTab = ref('system')
const templateName = ref('')
const cloudName = ref('')
const cloudDescription = ref('')
const cloudKeyword = ref('')

const systemTemplates = pageTemplates

const handleSaveAsTemplate = () => {
  const name = templateName.value.trim()
  if (!name) return
  emit('save-as-template', name)
  templateName.value = ''
}

const handleSaveAsCloudTemplate = () => {
  const name = cloudName.value.trim()
  if (!name) return
  emit('save-as-cloud-template', { name, description: cloudDescription.value.trim() || undefined })
  // L-3 修复（v7-r2）: 父级保存是异步的，此前 emit 后立即清空表单，失败（名称重复/超限/
  // schema 非法/网络）后用户输入丢失。emit 无法拿到父级异步结果，改为记录挂起态 + 列表快照，
  // 等 cloudSaving true→false 边沿判定：列表中出现快照外的新模板 = 保存成功才清空，
  // 否则保留输入（错误文案由 useCloudTemplates 统一 ElMessage 提示）。
  pendingCloudSave.value = { snapshotIds: new Set(props.cloudTemplates.map((tpl) => tpl.id)) }
}

/** 挂起中的云端保存（emit 时的 cloudTemplates id 快照），null = 无挂起 */
const pendingCloudSave = ref<{ snapshotIds: Set<string> } | null>(null)

watch(() => props.cloudSaving, (saving, prev) => {
  if (!pendingCloudSave.value || prev !== true || saving !== false) return
  const pending = pendingCloudSave.value
  pendingCloudSave.value = null
  // 本地校验失败时父级不置 cloudSaving（无 false 边沿），表单同样保留
  const saved = props.cloudTemplates.some((tpl) => !pending.snapshotIds.has(tpl.id))
  if (saved) {
    cloudName.value = ''
    cloudDescription.value = ''
  }
})

/** 打开弹窗即由父级拉取云端列表；云端保存表单在异步保存成功后才清空（L-3） */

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
.cloud-save-row { display: flex; gap: 8px; margin-bottom: 8px; }
.cloud-toolbar { display: flex; gap: 8px; align-items: center; margin-bottom: 12px; justify-content: space-between; }
.user-template-desc { font-size: 12px; color: #909399; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 360px; }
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
