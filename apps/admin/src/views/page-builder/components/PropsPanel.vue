<template>
  <div class="builder-sidebar builder-sidebar--right">
    <div class="sidebar-title">
      <span>{{ t('属性配置') }}</span>
      <el-button
        v-if="selectedBlock"
        size="small"
        text
        type="danger"
        @click="$emit('close')"
      >{{ t('关闭') }}</el-button>
    </div>

    <el-scrollbar
      v-if="selectedBlock"
      class="sidebar-scroll"
    >
      <el-form
        label-position="top"
        size="small"
      >
        <div class="props-header">
          <el-tag
            type="primary"
            effect="dark"
            size="small"
          >
            {{ getCompName(selectedBlock.type) }}
          </el-tag>
          <span class="props-desc">{{ getCompDesc(selectedBlock.type) }}</span>
        </div>

        <!-- P1-5: 属性搜索 -->
        <el-input
          v-model="propSearch"
          :placeholder="t('搜索属性...')"
          :prefix-icon="Search"
          clearable
          size="small"
          class="props-search"
        />

        <div class="props-visibility-row">
          <el-switch
            :model-value="!selectedBlock.props._hidden"
            :active-text="t('组件可见')"
            :inactive-text="t('组件隐藏')"
            size="small"
            @change="(val) => { updateProp('_hidden', !val); $emit('change') }"
          />
        </div>

        <template
          v-for="group in groupedProps"
          :key="group.name"
        >
          <el-collapse v-model="collapsedGroups">
            <el-collapse-item
              :name="group.name"
              :title="group.name"
            >
              <template
                v-for="prop in group.items"
                :key="prop.key"
              >
                <el-form-item :label="prop.label">
                  <el-input
                    v-if="prop.type === 'text'"
                    :model-value="selectedBlock.props[prop.key] as string"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @input="$emit('change')"
                  />
                  <el-input
                    v-else-if="prop.type === 'textarea'"
                    :model-value="selectedBlock.props[prop.key] as string"
                    type="textarea"
                    :rows="3"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @input="$emit('change')"
                  />
                  <el-input-number
                    v-else-if="prop.type === 'number'"
                    :model-value="selectedBlock.props[prop.key] as number"
                    :min="prop.min"
                    :max="prop.max"
                    :step="prop.step || 1"
                    style="width: 100%"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <el-slider
                    v-else-if="prop.type === 'slider'"
                    :model-value="selectedBlock.props[prop.key] as number"
                    :min="prop.min"
                    :max="prop.max"
                    :step="prop.step || 1"
                    show-input
                    :show-input-controls="false"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <div
                    v-else-if="prop.type === 'color'"
                    class="color-row"
                  >
                    <el-color-picker
                      :model-value="selectedBlock.props[prop.key] as string"
                      @update:model-value="(val) => updateProp(prop.key, val)"
                      @change="$emit('change')"
                    />
                    <el-input
                      :model-value="selectedBlock.props[prop.key] as string"
                      size="small"
                      style="width: 100px"
                      @update:model-value="(val) => updateProp(prop.key, val)"
                      @input="$emit('change')"
                    />
                  </div>
                  <el-select
                    v-else-if="prop.type === 'select'"
                    :model-value="selectedBlock.props[prop.key]"
                    style="width: 100%"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  >
                    <el-option
                      v-for="opt in prop.options"
                      :key="String(opt.value)"
                      :label="opt.label"
                      :value="opt.value"
                    />
                  </el-select>
                  <el-switch
                    v-else-if="prop.type === 'switch'"
                    :model-value="selectedBlock.props[prop.key] as boolean"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <div
                    v-else-if="prop.type === 'image'"
                    class="image-upload"
                  >
                    <el-input
                      :model-value="selectedBlock.props[prop.key] as string"
                      :placeholder="t('图片URL')"
                      @update:model-value="(val) => updateProp(prop.key, val)"
                      @input="$emit('change')"
                    />
                    <el-upload
                      :show-file-list="false"
                      :http-request="(opts) => handleImageUpload(opts, prop.key)"
                      accept="image/*"
                    >
                      <el-button
                        size="small"
                        :icon="Upload"
                      >{{ t('上传图片') }}</el-button>
                    </el-upload>
                    <el-image
                      v-if="selectedBlock.props[prop.key]"
                      :src="selectedBlock.props[prop.key] as string"
                      fit="cover"
                      style="width: 100%; height: 80px; margin-top: 8px; border-radius: 4px"
                    />
                  </div>
                  <ListEditor
                    v-else-if="prop.type === 'list'"
                    :model-value="selectedBlock.props[prop.key] as unknown as TableRecord[]"
                    :fields="prop.itemFields || []"
                    :default-item="getDefaultListItem(prop.itemFields)"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <IconPicker
                    v-else-if="prop.type === 'icon-picker'"
                    :model-value="selectedBlock.props[prop.key] as string"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <LinkPicker
                    v-else-if="prop.type === 'link-picker'"
                    :model-value="selectedBlock.props[prop.key] as string"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <RichTextEditor
                    v-else-if="prop.type === 'rich-text'"
                    :model-value="selectedBlock.props[prop.key] as string"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                  <!-- datetime-picker: 日期时间选择器，用于倒计时等组件 -->
                  <el-date-picker
                    v-else-if="prop.type === 'datetime-picker'"
                    :model-value="selectedBlock.props[prop.key] as string"
                    type="datetime"
                    :placeholder="t('选择日期时间')"
                    format="YYYY-MM-DD HH:mm:ss"
                    value-format="YYYY-MM-DD HH:mm:ss"
                    style="width: 100%"
                    @update:model-value="(val) => updateProp(prop.key, val)"
                    @change="$emit('change')"
                  />
                </el-form-item>
              </template>
            </el-collapse-item>
          </el-collapse>
        </template>

        <!-- P0-4: 页面设置落库（schema.settings），小程序端读取生效 -->
        <el-collapse v-model="collapsedGroups">
          <el-collapse-item
            :name="t('页面设置')"
            :title="t('页面设置')"
          >
            <el-form-item :label="t('页面背景色')">
              <div class="color-row">
                <el-color-picker
                  :model-value="pageSettings.bgColor"
                  @update:model-value="(v) => updatePageSettings('bgColor', v)"
                />
                <el-input
                  :model-value="pageSettings.bgColor"
                  size="small"
                  style="width: 100px"
                  @update:model-value="(v) => updatePageSettings('bgColor', v)"
                />
              </div>
            </el-form-item>
            <el-form-item :label="t('导航栏标题')">
              <el-input
                :model-value="pageSettings.navTitle"
                :placeholder="t('留空使用页面名称')"
                size="small"
                @update:model-value="(v) => updatePageSettings('navTitle', v)"
              />
            </el-form-item>
          </el-collapse-item>
        </el-collapse>
      </el-form>
    </el-scrollbar>

    <div
      v-else
      class="props-empty"
    >
      <div class="props-empty-icon">
        <el-icon
          size="28"
          color="#4f46e5"
        >
          <Setting />
        </el-icon>
      </div>
      <p class="props-empty-title">{{ t('选择组件以编辑') }}</p>
      <p class="props-empty-desc">{{ t('从左侧组件库拖入或点击添加组件，') }}</p>
      <p class="props-empty-desc">{{ t('然后在画布中选中即可编辑属性') }}</p>
      <div class="props-empty-tip">
        💡 提示：点击画布中的任意组件开始编辑
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/* eslint-disable vue/no-mutating-props */
import { ref, computed } from 'vue'
import { Upload, Setting, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { getComponentByType, type ComponentPropConfig, type ListItemField } from '../registry'
import { ossApi } from '@/api'
import type { BlockData, TableRecord } from '@/api'
import type { PageSettings } from '@feige/page-renderer-schema'
import ListEditor from '../list-editor.vue'
import IconPicker from '../icon-picker.vue'
import LinkPicker from '../link-picker.vue'
import RichTextEditor from '../rich-text-editor.vue'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const props = defineProps<{
  selectedBlock: BlockData | null
  /** P0-4: 页面级设置（schema.settings），保存时随 schema 落库 */
  pageSettings: PageSettings
}>()

const emit = defineEmits<{
  close: []
  change: []
  'update:pageSettings': [PageSettings]
}>()

const collapsedGroups = ref<string[]>(['间距'])
const propSearch = ref('')

const getCompName = (type: string) => getComponentByType(type)?.name || type
const getCompDesc = (type: string) => getComponentByType(type)?.description || ''

const selectedBlockPropsConfig = computed(() => {
  if (!props.selectedBlock) return []
  const config = getComponentByType(props.selectedBlock.type)
  return config?.propsConfig || []
})

/**
 * 分组计算：按 group 聚合；`advanced: true` 的项归入"高级设置"组（默认收起，消费既有死字段）；
 * 属性搜索非空时过滤 label/key 命中的项，无命中的组隐藏。
 */
const groupedProps = computed(() => {
  if (!selectedBlockPropsConfig.value.length) return []
  const advancedGroupName = t('高级设置')
  const query = propSearch.value.trim().toLowerCase()
  const groups: { name: string; items: ComponentPropConfig[] }[] = []
  const groupMap: Record<string, ComponentPropConfig[]> = {}
  const push = (g: string, prop: ComponentPropConfig) => {
    if (query && !prop.label.toLowerCase().includes(query) && !prop.key.toLowerCase().includes(query)) return
    if (!groupMap[g]) groupMap[g] = []
    groupMap[g].push(prop)
  }
  selectedBlockPropsConfig.value.forEach((prop) => {
    if (prop.advanced) push(advancedGroupName, prop)
    else push(prop.group || t('基础'), prop)
  })
  Object.entries(groupMap).forEach(([name, items]) => {
    groups.push({ name, items })
  })
  return groups
})

const updateProp = (key: string, value: unknown) => {
  if (props.selectedBlock) {
    props.selectedBlock.props[key] = value as string | number | boolean | null
  }
}

/** P0-4: 页面设置变更向父级（编辑器状态）回写，保存时随 schema 持久化 */
const updatePageSettings = (key: 'bgColor' | 'navTitle', value: string | null) => {
  emit('update:pageSettings', { ...props.pageSettings, [key]: value || undefined })
}

const handleImageUpload = async (options: { file: File }, propKey: string) => {
  try {
    const url = await ossApi.uploadImage(options.file)
    if (props.selectedBlock) {
      props.selectedBlock.props[propKey] = url
    }
    ElMessage.success(t('上传成功'))
  } catch {
    ElMessage.error(t('上传失败'))
  }
}

const getDefaultListItem = (fields?: ListItemField[]) => {
  if (!fields) return {}
  const obj: Record<string, string | number | boolean> = {}
  fields.forEach(f => {
    if (f.type === 'switch') obj[f.key] = false
    else if (f.type === 'number') obj[f.key] = 0
    else obj[f.key] = ''
  })
  return obj
}
</script>

<style scoped>
.sidebar-title { padding: 12px 16px; font-weight: 600; font-size: 14px; border-bottom: 1px solid #f0f0f0; display: flex; justify-content: space-between; align-items: center; }
.sidebar-scroll { flex: 1; }
.props-header { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; padding: 0 4px; }
.props-search { margin-bottom: 8px; }
.props-desc { font-size: 12px; color: #909399; }
.props-visibility-row { padding: 8px 4px 12px; border-bottom: 1px solid #f5f5f5; margin-bottom: 8px; }
.props-empty { text-align: center; padding: 48px 24px; color: #c0c4cc; display: flex; flex-direction: column; align-items: center; height: 100%; justify-content: center; }
.props-empty-icon { width: 56px; height: 56px; border-radius: 50%; background: #f5f3ff; display: flex; align-items: center; justify-content: center; margin-bottom: 16px; }
.props-empty-title { font-size: 14px; font-weight: 600; color: #606266; margin-bottom: 6px; }
.props-empty-desc { font-size: 12px; color: #c0c4cc; line-height: 1.6; margin: 0; }
.props-empty-tip { margin-top: 16px; padding: 8px 14px; background: #f5f7fa; border-radius: 8px; font-size: 12px; color: #909399; }
.color-row { display: flex; align-items: center; gap: 8px; }
.image-upload { display: flex; flex-direction: column; gap: 8px; }
:deep(.el-collapse-item__header) { font-size: 13px; font-weight: 600; }
:deep(.el-collapse-item__content) { padding-bottom: 0; }
:deep(.el-form-item--small) { margin-bottom: 12px; }
:deep(.el-form-item__label) { font-size: 12px; color: #666; padding-bottom: 4px; }
</style>
