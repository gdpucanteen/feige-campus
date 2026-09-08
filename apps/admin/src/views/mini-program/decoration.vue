<template>
  <div class="mp-decoration">
    <div class="page-header">
      <h2>{{ t('前端装修') }}</h2>
      <div class="header-actions">
        <el-button :icon="Refresh" @click="loadPages">{{ t('刷新') }}</el-button>
        <el-button type="primary" :icon="Plus" @click="goEditor()">{{ t('新建页面') }}</el-button>
      </div>
    </div>

    <!-- 提示 -->
    <el-alert
      :title="t('装修说明')"
      type="info"
      :closable="true"
      show-icon
      class="mb-16"
    >
      <template #default>
        {{ t('在此管理小程序端的页面布局。编辑完成后点击「发布到小程序」，页面将自动同步至小程序端。') }}
        {{ t('支持拖拽排序组件、实时预览、一键发布。') }}
      </template>
    </el-alert>

    <!-- 页面列表 -->
    <el-table v-loading="loading" :data="pages" stripe border>
      <el-table-column prop="pageName" :label="t('页面名称')" min-width="150">
        <template #default="{ row }">
          <div class="page-name-cell">
            <el-icon :size="16" color="#409eff"><Document /></el-icon>
            <span>{{ row.pageName }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="pageKey" :label="t('页面标识')" width="140">
        <template #default="{ row }">
          <el-tag size="small" type="info">{{ row.pageKey }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column :label="t('预览')" width="80" align="center">
        <template #default="{ row }">
          <el-tooltip :content="t('预览页面')" placement="top">
            <el-button size="small" :icon="View" circle @click="handlePreview(row)" />
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column prop="status" :label="t('状态')" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
            {{ row.status === 1 ? t('已发布') : t('草稿') }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="updateTime" :label="t('更新时间')" width="170" />
      <el-table-column :label="t('操作')" width="320" fixed="right">
        <template #default="{ row }">
          <el-button size="small" type="primary" :icon="Edit" @click="goEditor(row.id)">{{ t('编辑') }}</el-button>
          <el-button
            size="small"
            type="success"
            :icon="Upload"
            :loading="publishingId === row.id"
            @click="handlePublish(row)"
          >{{ t('发布到小程序') }}</el-button>
          <el-popconfirm :title="t('确认删除该页面？')" @confirm="handleDelete(row)">
            <template #reference>
              <el-button size="small" type="danger" :icon="Delete">{{ t('删除') }}</el-button>
            </template>
          </el-popconfirm>
        </template>
      </el-table-column>
    </el-table>

    <!-- 快捷入口: 系统预设页面 -->
    <el-card class="preset-card mt-20">
      <template #header><span>{{ t('系统预设页面') }}</span></template>
      <div class="preset-grid">
        <div
          v-for="preset in presetPages"
          :key="preset.key"
          class="preset-item"
          @click="goPresetEditor(preset.key)"
        >
          <div class="preset-icon">{{ preset.icon }}</div>
          <div class="preset-name">{{ preset.name }}</div>
          <el-tag v-if="isPageExists(preset.key)" type="success" size="small">{{ t('已创建') }}</el-tag>
          <el-tag v-else type="info" size="small">{{ t('未创建') }}</el-tag>
        </div>
      </div>
    </el-card>

    <!-- 预览弹窗 -->
    <el-dialog v-model="previewVisible" :title="t('页面预览')" width="420px" top="5vh">
      <div class="preview-phone">
        <div class="preview-statusbar">
          <span>9:41</span>
          <span>📶 🔋</span>
        </div>
        <div class="preview-content">
          <BlockRenderers
            v-for="block in previewBlocks"
            :key="block.id"
            :type="block.type"
            :data="block.props"
            :preview="true"
          />
          <el-empty v-if="previewBlocks.length === 0" :description="t('页面内容为空')" :image-size="80" />
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Plus, Refresh, Edit, Delete, Upload, View, Document } from '@element-plus/icons-vue'
import { pageBuilderApi, miniAppApi } from '@/api'
import type { TableRecord } from '@/api'
import BlockRenderers from '@/views/page-builder/block-renderers.vue'
import { parsePageSchema } from '@feige/page-renderer-schema'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const router = useRouter()
const loading = ref(false)
const pages = ref<TableRecord[]>([])
const publishingId = ref('')
const previewVisible = ref(false)
const previewBlocks = ref<TableRecord[]>([])

// 系统预设页面
const presetPages = [
  { key: 'home', name: t('首页'), icon: '🏠' },
  { key: 'discover', name: t('发现页'), icon: '🔍' },
  { key: 'services', name: t('服务中心'), icon: '🛠️' },
  { key: 'profile', name: t('个人中心'), icon: '👤' },
  { key: 'activity', name: t('活动页'), icon: '🎉' },
  { key: 'market', name: t('二手市场'), icon: '🛒' },
]

onMounted(() => loadPages())

const loadPages = async () => {
  loading.value = true
  try {
    const res = await miniAppApi.getPages()
    // 后端 /v1/page-builder/list 不支持 pageType 参数过滤，前端过滤小程序页面。
    // BUG-1修复: 统一口径为 pageType===2（后端为 Integer；'mini' 字符串永远不匹配，属死代码），
    // 编辑器新建页面已按 query 透传 pageType=2 落库
    pages.value = ((res || []) as TableRecord[]).filter((p: TableRecord) => Number(p.pageType) === 2)
  } catch {
    // 降级: 使用通用 pageBuilder list
    try {
      const res = await pageBuilderApi.list()
      pages.value = ((res || []) as TableRecord[]).filter((p: TableRecord) => Number(p.pageType) === 2)
    } catch { pages.value = [] }
  } finally { loading.value = false }
}

const goEditor = (id?: string) => {
  if (id) {
    router.push(`/page-builder/editor/${id}?from=mini`)
  } else {
    router.push('/page-builder/create?from=mini&pageType=mini')
  }
}

const goPresetEditor = (key: string) => {
  const existing = pages.value.find((p: TableRecord) => p.pageKey === key)
  if (existing) {
    goEditor(existing.id)
  } else {
    router.push(`/page-builder/create?from=mini&pageType=mini&pageKey=${key}`)
  }
}

const isPageExists = (key: string) => pages.value.some((p: TableRecord) => p.pageKey === key)

const handlePreview = async (row: TableRecord) => {
  try {
    const res = await pageBuilderApi.detail(row.id) as TableRecord
    // BUG-14修复: 与编辑器 loadPage 保持同一解析路径（支持 {schemaVersion,blocks} 对象格式与非法 JSON 容错），
    // 原裸 JSON.parse 在对象格式 schema 下会把非数组对象塞进 v-for 渲染出乱码
    const parsed = parsePageSchema((res.schema as string) || '[]')
    previewBlocks.value = parsed.ok ? (parsed.schema!.blocks as unknown as TableRecord[]) : []
    if (!parsed.ok) ElMessage.warning(t('页面数据格式异常'))
    previewVisible.value = true
  } catch { ElMessage.error(t('加载预览失败')) }
}

const handlePublish = async (row: TableRecord) => {
  publishingId.value = row.id
  try {
    // 先发布页面（使其 status=1）
    if (row.status !== 1) {
      const pageId = String(row.id ?? '')
      if (typeof pageBuilderApi.publishVersion === 'function') {
        await pageBuilderApi.publishVersion(pageId, {
          expectedVersion: typeof row.version === 'number' ? row.version : undefined,
          revisionId: row.draftVersionId ? String(row.draftVersionId) : undefined,
        })
      } else {
        await pageBuilderApi.publish(pageId)
      }
    }
    // 同步到小程序
    await miniAppApi.publishPage(row.id)
    ElMessage.success(`「${row.pageName}」已发布到小程序`)
    loadPages()
  } catch {
    ElMessage.error(t('发布失败，请重试'))
  } finally { publishingId.value = '' }
}

const handleDelete = async (row: TableRecord) => {
  try {
    await pageBuilderApi.delete(row.id)
    ElMessage.success(t('已删除'))
    loadPages()
  } catch { ElMessage.error(t('删除失败')) }
}
</script>

<style scoped lang="scss">
.mp-decoration {
  .page-header {
    display: flex; justify-content: space-between; align-items: center;
    margin-bottom: 20px;
    h2 { margin: 0; font-size: 20px; }
    .header-actions { display: flex; gap: 8px; }
  }
  .mb-16 { margin-bottom: 16px; }
  .mt-20 { margin-top: 20px; }
}

.page-name-cell {
  display: flex; align-items: center; gap: 6px;
}

.preset-card {
  .preset-grid {
    display: grid; grid-template-columns: repeat(6, 1fr); gap: 16px;
  }
  .preset-item {
    display: flex; flex-direction: column; align-items: center; gap: 8px;
    padding: 20px 12px; border-radius: 12px; border: 1px solid #ebeef5;
    cursor: pointer; transition: all 0.2s;
    &:hover { border-color: #409eff; box-shadow: 0 4px 12px rgba(64,158,255,0.1); transform: translateY(-2px); }
  }
  .preset-icon { font-size: 32px; }
  .preset-name { font-size: 14px; font-weight: 500; color: #303133; }
}

.preview-phone {
  width: 375px; margin: 0 auto; border: 8px solid #1a1a1a; border-radius: 32px;
  overflow: hidden; background: #f5f5f5; max-height: 70vh;
  .preview-statusbar {
    display: flex; justify-content: space-between; padding: 8px 16px;
    background: #fff; font-size: 12px; color: #333;
  }
  .preview-content {
    height: 60vh; overflow-y: auto; padding: 0;
  }
}
</style>
