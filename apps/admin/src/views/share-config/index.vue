<template>
  <div>
    <div class="page-header">
      <h2>{{ t('分享配置中心') }}</h2>
      <p class="page-header__desc">{{ t('配置各场景的分享卡片模板，包括标题、封面、路径等。配置即时生效。') }}</p>
    </div>

    <el-row :gutter="24">
      <!-- 左侧: 场景 Tab + 表单 -->
      <el-col :span="14">
        <el-card shadow="hover">
          <el-tabs v-model="activeScene" @tab-change="onSceneChange">
            <el-tab-pane
              v-for="scene in scenes"
              :key="scene.key"
              :label="t(scene.label)"
              :name="scene.key"
            />
          </el-tabs>

          <el-form
            v-loading="loading"
            label-width="140px"
            style="max-width: 600px"
            :model="formData"
          >
            <!-- 标题模板 -->
            <el-form-item :label="t('标题模板')">
              <el-input
                v-model="formData.titleTemplate"
                :placeholder="t('例: {title} - 肥哥校园')"
              />
              <div class="form-tip">
                {{ t('可用占位符: {title} 标题, {author} 作者') }}
              </div>
            </el-form-item>

            <!-- 路径模板 -->
            <el-form-item :label="t('路径模板')">
              <el-input
                v-model="formData.pathTemplate"
                :placeholder="t('例: pages/content-detail/index?id={id}')"
              />
              <div class="form-tip">
                {{ t('可用占位符: {id} 内容ID, {scene} 场景名') }}
              </div>
            </el-form-item>

            <!-- 默认封面图 -->
            <el-form-item :label="t('默认封面图')">
              <el-input
                v-model="formData.defaultImageUrl"
                :placeholder="t('输入图片 URL 或上传封面图')"
              />
              <ImageUpload
                v-model="formData.defaultImageUrl"
                style="margin-top: 8px"
              />
              <div class="form-tip">
                {{ t('推荐比例 5:4，未设置时由微信自动截图') }}
              </div>
            </el-form-item>

            <!-- 角标文案 -->
            <el-form-item :label="t('角标文案')">
              <el-input
                v-model="formData.badgeText"
                :placeholder="t('例: 热门、精选（留空不显示）')"
                maxlength="6"
                show-word-limit
              />
            </el-form-item>

            <!-- 主题色 -->
            <el-form-item :label="t('卡片主题色')">
              <el-color-picker v-model="formData.themeColor" />
              <el-input
                v-model="formData.themeColor"
                style="width: 200px; margin-left: 8px"
                :placeholder="t('#4F46E5')"
              />
            </el-form-item>

            <!-- 开关 -->
            <el-form-item :label="t('启用分享')">
              <el-switch v-model="formData.enabled" />
              <span class="form-tip" style="margin-left: 12px">
                {{ formData.enabled ? t('已启用') : t('已禁用') }}
              </span>
            </el-form-item>

            <!-- 保存按钮 -->
            <el-form-item>
              <el-button
                type="primary"
                :loading="saving"
                @click="handleSave"
              >{{ t('保存配置') }}</el-button>
              <el-button @click="handleReset">{{ t('重置为默认') }}</el-button>
            </el-form-item>
          </el-form>
        </el-card>
      </el-col>

      <!-- 右侧: 卡片预览 -->
      <el-col :span="10">
        <el-card shadow="hover" class="preview-card">
          <template #header>
            <span>{{ t('分享卡片预览') }}</span>
          </template>

          <!-- 模拟微信分享卡片 -->
          <div class="share-preview" :style="{ '--preview-color': formData.themeColor || '#4F46E5' }">
            <!-- 角标 -->
            <div v-if="formData.badgeText" class="share-preview__badge">
              {{ formData.badgeText }}
            </div>

            <!-- 封面图 -->
            <div class="share-preview__cover">
              <img
                v-if="formData.defaultImageUrl"
                :src="formData.defaultImageUrl"
                :alt="t('封面图')"
                @error="onPreviewImgError"
              />
              <div v-else class="share-preview__cover-placeholder">
                <el-icon size="32"><Picture /></el-icon>
                <span>{{ t('未设置封面图') }}</span>
              </div>
            </div>

            <!-- 标题 + 来源 -->
            <div class="share-preview__info">
              <div class="share-preview__title">
                {{ previewTitle }}
              </div>
              <div class="share-preview__source">
                {{ t('肥哥校园') }}
              </div>
            </div>
          </div>

          <!-- 预览说明 -->
          <el-alert
            :title="t('预览为模拟效果，实际以微信客户端渲染为准')"
            type="info"
            :closable="false"
            style="margin-top: 16px"
          />
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Picture } from '@element-plus/icons-vue'
import { bbsConfigApi } from '@/api'
import ImageUpload from '@/components/ImageUpload.vue'
import { useI18n } from 'vue-i18n'
// P2: 使用 Store 替代直接读 localStorage
import { useAuthStore } from '@/stores'

const { t } = useI18n()
// P2: 从 Store 获取 schoolId，替代直接读 localStorage
const authStore = useAuthStore()

// 场景定义
interface ShareScene {
  key: string
  label: string
  defaultConfig: ShareConfig
}

interface ShareConfig {
  titleTemplate: string
  pathTemplate: string
  defaultImageUrl: string
  badgeText: string
  themeColor: string
  enabled: boolean
}

const scenes: ShareScene[] = [
  {
    key: 'post',
    label: '帖子分享',
    defaultConfig: {
      titleTemplate: '{title} - 肥哥校园',
      pathTemplate: 'pages/content-detail/index?id={id}',
      defaultImageUrl: '',
      badgeText: '',
      themeColor: '#4F46E5',
      enabled: true,
    },
  },
  {
    key: 'secondhand',
    label: '二手分享',
    defaultConfig: {
      titleTemplate: '{title} - 校园二手',
      pathTemplate: 'package_trade/pages/secondhand/detail?id={id}',
      defaultImageUrl: '',
      badgeText: '二手',
      themeColor: '#10B981',
      enabled: true,
    },
  },
  {
    key: 'party',
    label: '组局分享',
    defaultConfig: {
      titleTemplate: '{title} - 校园组局',
      pathTemplate: 'package_trade/pages/party-detail/index?id={id}',
      defaultImageUrl: '',
      badgeText: '组局',
      themeColor: '#F59E0B',
      enabled: true,
    },
  },
  {
    key: 'activity',
    label: '活动分享',
    defaultConfig: {
      titleTemplate: '{title} - 校园活动',
      pathTemplate: 'package_misc/pages/activity-list/index?id={id}',
      defaultImageUrl: '',
      badgeText: '活动',
      themeColor: '#7C3AED',
      enabled: true,
    },
  },
  {
    key: 'default',
    label: '默认分享',
    defaultConfig: {
      titleTemplate: '{title} - 肥哥校园',
      pathTemplate: 'pages/index/index',
      defaultImageUrl: '',
      badgeText: '',
      themeColor: '#4F46E5',
      enabled: true,
    },
  },
]

const activeScene = ref('post')
const loading = ref(false)
const saving = ref(false)

const formData = reactive<ShareConfig>({
  titleTemplate: '',
  pathTemplate: '',
  defaultImageUrl: '',
  badgeText: '',
  themeColor: '#4F46E5',
  enabled: true,
})

// 预览标题（插值示例）
const previewTitle = computed(() => {
  const scene = scenes.find(s => s.key === activeScene.value)
  const sampleTitle = scene ? t(scene.label) : t('示例标题')
  return formData.titleTemplate
    ? formData.titleTemplate.replace('{title}', sampleTitle).replace('{author}', t('示例作者'))
    : sampleTitle
})

// 获取当前场景的 configKey
const getConfigKey = (scene: string) => `share.config.${scene}`

// 加载配置
// P0修复: 添加请求序号守卫，防止场景Tab快速切换时慢旧响应覆盖新响应
let configRequestSeq = 0
const loadConfig = async () => {
  const currentSeq = ++configRequestSeq
  const sceneKey = activeScene.value
  loading.value = true
  try {
    const schoolId = authStore.schoolId
    const data = await bbsConfigApi.list({ schoolId }) as Array<Record<string, unknown>>
    // P0修复: 如果用户已切换到其他场景，丢弃这个过期的响应
    if (currentSeq !== configRequestSeq) return
    const configKey = getConfigKey(sceneKey)
    const found = data?.find((item: Record<string, unknown>) => item.configKey === configKey)

    if (found && found.configValue) {
      const parsed = typeof found.configValue === 'string'
        ? JSON.parse(found.configValue as string)
        : found.configValue
      Object.assign(formData, {
        titleTemplate: parsed.titleTemplate || '',
        pathTemplate: parsed.pathTemplate || '',
        defaultImageUrl: parsed.defaultImageUrl || '',
        badgeText: parsed.badgeText || '',
        themeColor: parsed.themeColor || '#4F46E5',
        enabled: parsed.enabled !== false,
      })
    } else {
      // 未找到配置，使用默认值
      const scene = scenes.find(s => s.key === sceneKey)
      if (scene) {
        Object.assign(formData, scene.defaultConfig)
      }
    }
  } catch (e) {
    if (currentSeq !== configRequestSeq) return
    console.warn('加载分享配置失败', e)
    // 加载失败使用默认值
    const scene = scenes.find(s => s.key === sceneKey)
    if (scene) {
      Object.assign(formData, scene.defaultConfig)
    }
  } finally {
    if (currentSeq === configRequestSeq) loading.value = false
  }
}

// 保存配置
const handleSave = async () => {
  if (!formData.titleTemplate) {
    ElMessage.warning(t('请输入标题模板'))
    return
  }

  saving.value = true
  try {
    const configKey = getConfigKey(activeScene.value)
    const configValue = JSON.stringify({
      titleTemplate: formData.titleTemplate,
      pathTemplate: formData.pathTemplate,
      defaultImageUrl: formData.defaultImageUrl,
      badgeText: formData.badgeText,
      themeColor: formData.themeColor,
      enabled: formData.enabled,
    })

    await bbsConfigApi.save({
      configKey,
      configValue,
      schoolId: authStore.schoolId || undefined,
      description: `分享配置 - ${activeScene.value}`,
    })

    ElMessage.success(t('配置保存成功'))
  } catch (e) {
    console.error('保存分享配置失败', e)
    ElMessage.error(t('保存失败'))
  } finally {
    saving.value = false
  }
}

// 重置为默认
const handleReset = () => {
  const scene = scenes.find(s => s.key === activeScene.value)
  if (scene) {
    Object.assign(formData, scene.defaultConfig)
    ElMessage.info(t('已重置为默认配置（需点击保存才生效）'))
  }
}

// 切换场景时加载对应配置
const onSceneChange = () => {
  loadConfig()
}

// 预览图片加载失败
const onPreviewImgError = (e: Event) => {
  const target = e.target as HTMLImageElement
  target.style.display = 'none'
}

onMounted(() => {
  loadConfig()
})
</script>

<style scoped>
.page-header {
  margin-bottom: 24px;
}
.page-header h2 {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.5px;
  margin: 0;
}
.page-header__desc {
  font-size: 13px;
  color: #999;
  margin: 4px 0 0;
}

.form-tip {
  font-size: 12px;
  color: #999;
  margin-top: 4px;
}

/* 分享卡片预览 */
.share-preview {
  width: 100%;
  max-width: 400px;
  border-radius: 8px;
  overflow: hidden;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.1);
  position: relative;
  margin: 0 auto;
}

.share-preview__badge {
  position: absolute;
  top: 8px;
  right: 8px;
  background: var(--preview-color, #4F46E5);
  color: #fff;
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 4px;
  z-index: 1;
}

.share-preview__cover {
  width: 100%;
  aspect-ratio: 5 / 4;
  background: #f5f5f5;
  overflow: hidden;
}

.share-preview__cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.share-preview__cover-placeholder {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: #ccc;
  font-size: 13px;
}

.share-preview__info {
  padding: 12px 16px;
  background: #fff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.share-preview__title {
  font-size: 14px;
  color: #333;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex: 1;
}

.share-preview__source {
  font-size: 12px;
  color: #999;
  flex-shrink: 0;
}

.preview-card {
  position: sticky;
  top: 20px;
}
</style>
