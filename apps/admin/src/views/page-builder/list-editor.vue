<template>
  <div class="list-editor">
    <div
      v-for="(item, index) in modelValue"
      :key="index"
      class="list-item"
    >
      <div class="list-item-header">
        <span class="list-item-title">{{ t('项') }} {{ index + 1 }}</span>
        <div class="list-item-actions">
          <el-button
            size="small"
            text
            :icon="Top"
            :disabled="index === 0"
            @click="moveUp(index)"
          />
          <el-button
            size="small"
            text
            :icon="Bottom"
            :disabled="index === modelValue.length - 1"
            @click="moveDown(index)"
          />
          <el-button
            size="small"
            text
            type="danger"
            :icon="Delete"
            @click="remove(index)"
          />
        </div>
      </div>
      <div class="list-item-body">
        <div
          v-for="field in fields"
          :key="field.key"
          class="list-field"
        >
          <label class="list-field-label">{{ field.label }}</label>
          <!-- 文本 -->
          <el-input
            v-if="field.type === 'text'"
            :model-value="item[field.key] as string"
            size="small"
            @update:model-value="(v: string) => item[field.key] = v"
          />
          <!-- 数字 -->
          <el-input-number
            v-else-if="field.type === 'number'"
            :model-value="item[field.key] as number"
            size="small"
            style="width: 100%"
            :controls="false"
            @update:model-value="(v: number | undefined) => item[field.key] = v ?? 0"
          />
          <!-- 图片 -->
          <div
            v-else-if="field.type === 'image'"
            class="list-image"
          >
            <el-input
              :model-value="item[field.key] as string"
              size="small"
              :placeholder="t('图片URL')"
              @update:model-value="(v: string) => item[field.key] = v"
            />
            <el-upload
              :show-file-list="false"
              :http-request="(opts) => handleUpload(opts, item, field.key)"
              accept="image/*"
            >
              <el-button
                size="small"
                :icon="Upload"
              >{{ t('上传') }}</el-button>
            </el-upload>
            <el-image
              v-if="item[field.key]"
              :src="item[field.key] as string"
              fit="cover"
              style="width: 60px; height: 60px; border-radius: 4px"
            />
          </div>
          <!-- 图标选择器 -->
          <IconPicker
            v-else-if="field.type === 'icon-picker'"
            :model-value="item[field.key] as string"
            @update:model-value="(v: string) => item[field.key] = v"
          />
          <!-- 链接选择器 -->
          <LinkPicker
            v-else-if="field.type === 'link-picker'"
            :model-value="item[field.key] as string"
            @update:model-value="(v: string) => item[field.key] = v"
          />
          <!-- 颜色 -->
          <div
            v-else-if="field.type === 'color'"
            class="list-color"
          >
            <el-color-picker
              :model-value="item[field.key] as string"
              size="small"
              @update:model-value="(v: string | null) => item[field.key] = v ?? ''"
            />
            <el-input
              :model-value="item[field.key] as string"
              size="small"
              style="width: 100px"
              @update:model-value="(v: string) => item[field.key] = v"
            />
          </div>
          <!-- 开关 -->
          <el-switch
            v-else-if="field.type === 'switch'"
            :model-value="item[field.key] as boolean"
            @update:model-value="(v: string | number | boolean) => item[field.key] = v"
          />
          <!-- 下拉 -->
          <el-select
            v-else-if="field.type === 'select'"
            :model-value="item[field.key]"
            size="small"
            style="width: 100%"
            @update:model-value="(v: string | number | boolean) => item[field.key] = v"
          >
            <el-option
              v-for="opt in field.options"
              :key="String(opt.value)"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </div>
      </div>
    </div>
    <el-button
      size="small"
      type="primary"
      plain
      :icon="Plus"
      style="width: 100%; margin-top: 8px"
      @click="add"
    >{{ t('添加') }}</el-button>
  </div>
</template>

<script setup lang="ts">
import { Top, Bottom, Delete, Plus, Upload } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import IconPicker from './icon-picker.vue'
import LinkPicker from './link-picker.vue'
import { ossApi } from '@/api'
import type { TableRecord } from '@/api'
import type { ListItemField } from './registry'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const { modelValue, fields, defaultItem } = defineProps<{
  modelValue: TableRecord[]
  fields: ListItemField[]
  defaultItem?: Record<string, unknown>
}>()

const emit = defineEmits(['update:modelValue', 'change'])

const update = (val: TableRecord[]) => {
  emit('update:modelValue', val)
  emit('change')
}

const add = () => {
  const newItem = { ...JSON.parse(JSON.stringify(defaultItem || {})) }
  const newArr = [...modelValue, newItem]
  update(newArr)
}

const remove = (index: number) => {
  const newArr = modelValue.filter((_, i) => i !== index)
  update(newArr)
}

const moveUp = (index: number) => {
  if (index === 0) return
  const arr = [...modelValue]
  ;[arr[index - 1], arr[index]] = [arr[index], arr[index - 1]]
  update(arr)
}

const moveDown = (index: number) => {
  if (index === modelValue.length - 1) return
  const arr = [...modelValue]
  ;[arr[index + 1], arr[index]] = [arr[index], arr[index + 1]]
  update(arr)
}

const handleUpload = async (options: { file: File }, item: TableRecord, key: string) => {
  try {
    const url = await ossApi.uploadImage(options.file)
    item[key] = url
    ElMessage.success(t('上传成功'))
  } catch { ElMessage.error(t('上传失败')) }
}
</script>

<style scoped>
.list-editor { width: 100%; }
.list-item { border: 1px solid #e8e8e8; border-radius: 8px; margin-bottom: 8px; overflow: hidden; }
.list-item-header { display: flex; justify-content: space-between; align-items: center; padding: 6px 10px; background: #f9f9f9; border-bottom: 1px solid #f0f0f0; }
.list-item-title { font-size: 12px; color: #666; font-weight: 600; }
.list-item-actions { display: flex; gap: 4px; }
.list-item-body { padding: 8px 10px; display: flex; flex-direction: column; gap: 8px; }
.list-field { display: flex; flex-direction: column; gap: 2px; }
.list-field-label { font-size: 11px; color: #999; }
.list-image { display: flex; align-items: center; gap: 4px; flex-wrap: wrap; }
.list-color { display: flex; align-items: center; gap: 8px; }
</style>
