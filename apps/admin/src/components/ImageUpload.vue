<template>
  <div class="image-upload">
    <el-input
      v-model="imageUrl"
      :placeholder="t('图片URL')"
      style="flex: 1"
    />
    <el-upload
      :show-file-list="false"
      :http-request="handleUpload"
      accept="image/*"
    >
      <el-button
        :icon="Upload"
        :loading="uploading"
      >
        {{ t('上传') }}
      </el-button>
    </el-upload>
    <el-image
      v-if="imageUrl"
      :src="imageUrl"
      fit="cover"
      style="width: 80px; height: 80px; border-radius: 4px; border: 1px solid #e8e8e8"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { Upload } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { ossApi } from '@/api'
import type { TableRecord } from '@/api'
import { validateImageFile } from '@/utils/frontend-helpers'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

const { modelValue } = defineProps<{ modelValue: string }>()
const emit = defineEmits(['update:modelValue'])

const uploading = ref(false)

const imageUrl = computed({
  get: () => modelValue || '',
  set: (val: string) => emit('update:modelValue', val),
})

const handleUpload = async (options: TableRecord) => {
  // Bug #12: 上传前校验文件类型和大小
  const file = options.file as File
  const check = validateImageFile(file)
  if (!check.valid) {
    ElMessage.error(check.error!)
    return
  }
  uploading.value = true
  try {
    const url = await ossApi.uploadImage(options.file)
    imageUrl.value = url
    ElMessage.success(t('上传成功'))
  } catch {
    ElMessage.error(t('上传失败'))
  } finally {
    uploading.value = false
  }
}
</script>

<style scoped>
.image-upload { display: flex; align-items: center; gap: 8px; }
</style>
