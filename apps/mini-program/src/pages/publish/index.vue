<template>
  <view class="publish-page">
    <CustomNavBar :title="t('发帖')" show-back />
    <view class="form">
      <input v-model="form.title" class="form__input" :placeholder="t('请输入标题')" @input="saveDraft" />
      <textarea v-model="form.contentText" class="form__textarea" :placeholder="t('分享你的想法...')" @input="saveDraft" />
      <view class="form__plate t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="goChoosePlate">
        <!-- BUG-11修复: 后端 Plate 实体字段为 name（无 plateName） -->
        <text>{{ selectedPlate ? (selectedPlate.name || t('选择板块')) : t('选择板块') }}</text>
        <text>›</text>
      </view>
      <!-- P1-12b: 位置（POI） -->
      <view class="form__plate t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="choosePlace">
        <view class="u-inline-row"><view class="fi fi--xs fi-location" /><text>{{ form.place || t('添加位置') }}</text></view>
        <text>{{ form.place ? '×' : '›' }}</text>
      </view>
      <!-- P2-4: 失物招领结构化模板（板块名含"失物/招领/寻物"时启用） -->
      <view v-if="lostFoundMode" class="form__lf">
        <view class="form__lf-types">
          <view
            :class="['form__lf-type', 't-press', 'u-inline-row', { 'form__lf-type--lost': lfType === 3 }]"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="lfType = 3">
            <view class="fi fi--xs fi-search" />
            <text>{{ t('我丢失了物品') }}</text>
          </view>
          <view
            :class="['form__lf-type', 't-press', 'u-inline-row', { 'form__lf-type--found': lfType === 4 }]"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="lfType = 4">
            <view class="fi fi--xs fi-party" />
            <text>{{ t('我捡到了物品') }}</text>
          </view>
        </view>
        <input v-model="lfItem" class="form__lf-input" :placeholder="t('物品名称（如：校园卡/雨伞/耳机）')" :maxlength="30" />
        <picker mode="date" :value="lfDate" @change="(e: any) => lfDate = e.detail.value">
          <view class="form__lf-input form__lf-date">
            <text :class="{ 'form__lf-date--filled': lfDate }">{{ lfDate || t('发生日期') }}</text>
          </view>
        </picker>
      </view>
      <!-- 话题标签输入 -->
      <view class="form__topics">
        <text class="form__topics-label">{{ t('话题') }}</text>
        <view class="form__tags">
          <view v-for="(tag, i) in topicTags" :key="i" class="form__tag">
            <text>#{{ tag }}</text>
            <text class="form__tag-remove t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="removeTag(i)">×</text>
          </view>
          <input
            v-if="topicTags.length < 5"
            v-model="tagInput"
            class="form__tag-input"
            :placeholder="topicTags.length === 0 ? t('添加话题标签') : t('继续添加')"
            :maxlength="20"
            confirm-type="done"
            @confirm="addTag"
            @blur="addTag"
          />
        </view>
      </view>
      <!-- 图片/视频上传 -->
      <view class="form__images">
        <view class="form__images-grid">
          <view v-for="(img, i) in images" :key="i" class="form__image-item">
            <image class="form__image-preview" :src="img" mode="aspectFill" @tap="previewImage(i)" />
            <text class="form__image-remove t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="removeImage(i)">×</text>
            <view v-if="i > 0" class="form__image-move form__image-move--left t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="moveImage(i, -1)"><text>‹</text></view>
            <view v-if="i < images.length - 1" class="form__image-move form__image-move--right t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="moveImage(i, 1)"><text>›</text></view>
            <view class="form__image-index"><text>{{ i + 1 }}</text></view>
          </view>
          <!-- P3-17: 视频预览 -->
          <view v-if="videoFile" class="form__image-item form__video-item">
            <video
              class="form__image-preview"
              :src="videoFile"
              :controls="false"
              :autoplay="false"
              object-fit="cover"
              style="width: 100%; height: 100%;"
            />
            <text class="form__image-remove t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="removeVideo">×</text>
            <view class="form__image-index"><view class="fi fi--2xs fi-film" /></view>
          </view>
          <view v-if="images.length < 9 && !videoFile" class="form__image-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseImages">
            <text class="form__image-add-icon">+</text>
            <text class="form__image-add-text">{{ t('添加图片') }}</text>
          </view>
          <!-- P3-17: 视频上传入口 -->
          <view v-if="!videoFile && images.length === 0" class="form__image-add form__video-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseVideo">
            <view class="fi fi--xl fi-film form__image-add-icon" />
            <text class="form__image-add-text">{{ t('添加视频') }}</text>
          </view>
        </view>
        <text class="form__images-count">{{ images.length }}/9{{ videoFile ? ' +1' : '' }}</text>
      </view>
      <!-- 草稿提示 -->
      <view v-if="hasDraft && !form.title && !form.contentText" class="form__draft-hint t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="restoreDraft">
        <view class="u-inline-row"><view class="fi fi--xs fi-pen" /><text>{{ t('恢复草稿') }}</text></view>
        <text class="form__draft-clear t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="clearDraft">{{ t('清除') }}</text>
      </view>
      <view v-if="draftSaved" class="form__draft-status"><view class="u-inline-row"><view class="fi fi--xs fi-check" /><text>{{ t('草稿已自动保存') }}</text></view></view>
      <!-- P1-7: 草稿箱 -->
      <view class="form__draftbox-bar">
        <view class="form__draftbox-btn t-press u-inline-row" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="toggleDraftBox"><view class="fi fi--xs fi-folder" /><text>{{ t('草稿箱') }} ({{ draftBox.length }})</text></view>
        <text v-if="form.title || form.contentText" class="form__draftbox-save t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="saveToDraftBox">{{ t('存入草稿箱') }}</text>
      </view>
      <view v-if="showDraftBox" class="form__draftbox">
        <view v-if="draftBox.length === 0" class="form__draftbox-empty"><text>{{ t('草稿箱为空') }}</text></view>
        <view v-for="item in draftBox" :key="item.id" class="form__draftbox-item">
          <view class="form__draftbox-info t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="restoreFromDraftBox(item)">
            <text class="form__draftbox-title">{{ item.title || t('无标题') }}</text>
            <text class="form__draftbox-meta">{{ formatDraftTime(item.savedAt) }}</text>
          </view>
          <view class="form__draftbox-delete t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop="deleteFromDraftBox(item.id)"><view class="fi fi--sm fi-trash" /></view>
        </view>
      </view>
      <!-- 内容审核提示 -->
      <view v-if="moderationWarning" class="form__moderation-warning">
        <view class="form__moderation-icon u-inline-row"><view class="fi fi--xs fi-alert" /></view>
        <text class="form__moderation-text">{{ moderationWarning }}</text>
      </view>
      <!-- L1: 字数统计 -->
      <view class="form__word-count">
        <text :class="['form__word-count-text', { 'form__word-count-text--over': form.contentText.length > 5000 }]">{{ form.contentText.length }} / 5000</text>
        <view v-if="readTimeEst > 0" class="form__word-count-read u-inline-row"><view class="fi fi--2xs fi-clock" /><text>~{{ readTimeEst }}min</text></view>
      </view>
      <view class="form__anon-toggle">
  <view class="form__anon-label u-inline-row"><view class="fi fi--xs fi-lock" /><text>{{ t('匿名发布') }}</text></view>
  <switch :checked="form.isAnonymous" color="#4f46e5" @change="(e: any) => form.isAnonymous = e.detail.value" />
</view>
      <!-- P1-12: 可见范围（后端 P0-4 已生效：仅自己可见的帖子不进入信息流/搜索） -->
      <view class="form__visible">
        <view class="form__visible-label u-inline-row"><view class="fi fi--xs fi-eye" /><text>{{ t('可见范围') }}</text></view>
        <view class="form__visible-opts">
          <text
            :class="['form__visible-opt', { 'form__visible-opt--active': form.visibleRange === 0 }]"
            class="t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="form.visibleRange = 0">{{ t('公开') }}</text>
          <text
            :class="['form__visible-opt', { 'form__visible-opt--active': form.visibleRange === 1 }]"
            class="t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="form.visibleRange = 1">{{ t('仅自己可见') }}</text>
        </view>
      </view>
<button class="form__submit" :loading="submitting" :disabled="!!moderationWarning" @tap="handleSubmit">{{ t('发布') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive, onUnmounted, watch, computed } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi } from '@/services/api'
import { BASE_URL } from '@/services/api/core'
import { useAuthStore } from '@/stores/auth'
import { useContentModeration } from '@/composables/useContentModeration'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const { moderatePost, moderatePostAsync } = useContentModeration()
const auth = useAuthStore()
const submitting = ref(false)
const draftSaved = ref(false)
const hasDraft = ref(false)
const moderationWarning = ref('')

// 实时内容审核定时器引用
let moderationTimer: ReturnType<typeof setTimeout> | null = null

// 草稿箱 — localStorage 自动保存/恢复
const DRAFT_KEY = 'feige_publish_draft'

interface DraftData {
  title: string
  contentText: string
  plateId: string
  /** BUG-11修复: 后端 Plate 实体字段为 name */
  plateName?: string
  topicTags?: string
  visibleRange?: number
  place?: string
  savedAt: number
}

// P1-7: 草稿箱 — 多草稿列表（手动存入，最多20条）
const DRAFT_BOX_KEY = 'feige_publish_draft_box'
const DRAFT_BOX_MAX = 20
interface DraftBoxItem {
  id: string
  title: string
  contentText: string
  plateId: string
  plateName?: string
  topicTags?: string
  visibleRange?: number
  place?: string
  savedAt: number
}
const showDraftBox = ref(false)
const draftBox = ref<DraftBoxItem[]>([])

const loadDraftBox = () => {
  try {
    const raw = Taro.getStorageSync(DRAFT_BOX_KEY)
    draftBox.value = Array.isArray(raw) ? raw : []
  } catch { draftBox.value = [] }
}

const toggleDraftBox = () => {
  showDraftBox.value = !showDraftBox.value
  if (showDraftBox.value) loadDraftBox()
}

const formatDraftTime = (ts: number): string => {
  try {
    const d = new Date(ts)
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  } catch { return '' }
}

const saveToDraftBox = () => {
  if (!form.title && !form.contentText) {
    Taro.showToast({ title: t('内容为空，无需保存'), icon: 'none' })
    return
  }
  loadDraftBox()
  const item: DraftBoxItem = {
    id: `d_${Date.now()}_${Math.random().toString(36).slice(2, 6)}`,
    title: form.title,
    contentText: form.contentText,
    plateId: form.plateId,
    plateName: selectedPlate.value?.name,
    topicTags: form.topicTags,
    visibleRange: form.visibleRange,
    place: form.place,
    savedAt: Date.now(),
  }
  draftBox.value = [item, ...draftBox.value].slice(0, DRAFT_BOX_MAX)
  try {
    Taro.setStorageSync(DRAFT_BOX_KEY, draftBox.value)
    Taro.showToast({ title: t('已存入草稿箱'), icon: 'success', duration: 800 })
  } catch { Taro.showToast({ title: t('保存失败'), icon: 'none' }) }
}

const restoreFromDraftBox = (item: DraftBoxItem) => {
  form.title = item.title || ''
  form.contentText = item.contentText || ''
  form.plateId = item.plateId || ''
  form.visibleRange = item.visibleRange ?? 0
  if (item.plateName) {
    selectedPlate.value = { plateId: item.plateId, name: item.plateName }
  }
  topicTags.value = item.topicTags ? item.topicTags.split(',').filter(Boolean) : []
  form.topicTags = item.topicTags || ''
  form.place = item.place || ''
  showDraftBox.value = false
  Taro.showToast({ title: t('草稿已恢复'), icon: 'none', duration: 800 })
}

const deleteFromDraftBox = (id: string) => {
  draftBox.value = draftBox.value.filter(d => d.id !== id)
  try { Taro.setStorageSync(DRAFT_BOX_KEY, draftBox.value) } catch { /* ignore */ }
}

const checkDraft = () => {
  try {
    const raw = Taro.getStorageSync(DRAFT_KEY)
    if (raw) { hasDraft.value = true }
  } catch { /* ignore */ }
}

// P1修复: 草稿防抖 — 内存暂存 + 延迟落盘，避免每次按键触发同步 IO
let draftDirty = false
let draftDebounceTimer: ReturnType<typeof setTimeout> | null = null
const DRAFT_DEBOUNCE_MS = 2000

/** 将草稿真正写入 storage（同步操作） */
const flushDraft = () => {
  if (draftDebounceTimer) {
    clearTimeout(draftDebounceTimer)
    draftDebounceTimer = null
  }
  if (!draftDirty) return
  draftDirty = false
  if (!form.title && !form.contentText) return
  try {
    const draft: DraftData = {
      title: form.title,
      contentText: form.contentText,
      plateId: form.plateId,
      // BUG-11修复: choose-plate 回传的是 name 字段
      plateName: selectedPlate.value?.name,
      topicTags: form.topicTags,
      visibleRange: form.visibleRange,
      place: form.place,
      savedAt: Date.now(),
    }
    Taro.setStorageSync(DRAFT_KEY, draft)
    draftSaved.value = true
    setTimeout(() => { draftSaved.value = false }, 2000)
  } catch { /* ignore */ }
}

/** 标记草稿已变脏，延迟落盘（防抖） */
const saveDraft = () => {
  draftDirty = true
  if (draftDebounceTimer) clearTimeout(draftDebounceTimer)
  draftDebounceTimer = setTimeout(flushDraft, DRAFT_DEBOUNCE_MS)
}

const restoreDraft = () => {
  try {
    const draft = Taro.getStorageSync(DRAFT_KEY) as DraftData
    if (draft) {
      form.title = draft.title || ''
      form.contentText = draft.contentText || ''
      form.plateId = draft.plateId || ''
      form.visibleRange = draft.visibleRange ?? 0
      form.place = draft.place || ''
      if (draft.topicTags) {
        topicTags.value = draft.topicTags.split(',').filter(Boolean)
        form.topicTags = draft.topicTags
      }
      if (draft.plateName) {
        selectedPlate.value = { plateId: draft.plateId, name: draft.plateName }
      }
      hasDraft.value = false
      Taro.showToast({ title: t('草稿已恢复'), icon: 'none', duration: 800 })
    }
  } catch { /* ignore */ }
}

const clearDraft = () => {
  try { Taro.removeStorageSync(DRAFT_KEY) } catch { /* ignore */ }
  hasDraft.value = false
  Taro.showToast({ title: t('草稿已清除'), icon: 'none', duration: 800 })
}

// 自动保存定时器
let draftTimer: ReturnType<typeof setInterval> | null = null
// BUG-11修复: 后端 Plate 实体字段为 name（无 plateName）
interface PlateItem {
  plateId: string
  name?: string
  [key: string]: unknown
}

const selectedPlate = ref<PlateItem | null>(null)
const form = reactive({ title: '', contentText: '', plateId: '', schoolId: auth.schoolId, contentType: 0, visibleRange: 0, topicTags: '', isAnonymous: false, mediaType: 0, place: '' })

// ============ P2-4: 失物招领结构化模板 ============
// 约定：板块名含"失物/招领/寻物"即启用模板；contentType 3=丢失 4=捡到（复用现有 feed 过滤链路，零 schema 变更）
const lostFoundMode = computed(() => {
  const name = (selectedPlate.value?.name as string) || ''
  return /失物|招领|寻物/.test(name)
})
const lfType = ref<3 | 4>(3)
const lfItem = ref('')
const lfDate = ref('')

// P1-12b: 选择位置（POI）
const choosePlace = () => {
  if (form.place) {
    // 已有位置时点击为清除
    form.place = ''
    return
  }
  Taro.chooseLocation({
    success: (res) => {
      // 只保留地点名，避免过长
      form.place = (res.name || res.address || '').slice(0, 50)
    },
    fail: () => { /* 用户取消 */ },
  })
}
// P3-17: 视频文件
const videoFile = ref<string>('')
const videoUrl = ref<string>('')

// P0修复: watch 移到 form 声明之后，避免 TDZ 崩溃
watch([() => form.title, () => form.contentText, () => form.topicTags], () => {
  if (moderationTimer) clearTimeout(moderationTimer)
  moderationTimer = setTimeout(() => {
    const result = moderatePost(form.title, form.contentText, form.topicTags)
    moderationWarning.value = result.passed ? '' : result.warning
  }, 500)
}, { immediate: false })

// 话题标签
const topicTags = ref<string[]>([])
const tagInput = ref('')

const addTag = () => {
  const tag = tagInput.value.trim()
  if (!tag) return
  if (tag.length > 20) { Taro.showToast({ title: t('标签不能超过20字'), icon: 'none' }); return }
  if (topicTags.value.includes(tag)) { Taro.showToast({ title: t('标签已存在'), icon: 'none' }); return }
  if (topicTags.value.length >= 5) { Taro.showToast({ title: t('最多5个标签'), icon: 'none' }); return }
  topicTags.value.push(tag)
  tagInput.value = ''
  form.topicTags = topicTags.value.join(',')
  saveDraft()
}

const removeTag = (index: number) => {
  topicTags.value.splice(index, 1)
  form.topicTags = topicTags.value.join(',')
  saveDraft()
}

// 修复: 使用具名回调以便卸载时清理
const choosePlateCallback = (plate: PlateItem) => {
  selectedPlate.value = plate
  form.plateId = plate.plateId
}

useLoad((options) => {
  // 接收选板块回调
  Taro.eventCenter.once('choosePlate', choosePlateCallback)
  // P0-3: 板块详情页"发帖"入口 — 预选板块
  if (options?.plateId) {
    selectedPlate.value = { plateId: options.plateId }
    form.plateId = options.plateId
    // 拉取板块名用于展示
    contentApi.getPlateInfo(options.plateId).then((p) => {
      const name = (p as Record<string, unknown>)?.name
      if (selectedPlate.value?.plateId === options.plateId && name) {
        selectedPlate.value = { plateId: options.plateId, name: String(name) }
      }
    }).catch(() => { /* ignore */ })
  }
  // 检查是否有草稿
  checkDraft()
  // 启动自动保存定时器（每30秒兜底落盘）
  draftTimer = setInterval(flushDraft, 30000)
})

// 修复: 页面卸载时移除事件监听，防止内存泄漏
// M3修复: 同时清理 setTimeout，防止卸载后执行导航
let navTimer: ReturnType<typeof setTimeout> | null = null
onUnmounted(() => {
  Taro.eventCenter.off('choosePlate', choosePlateCallback)
  if (navTimer) clearTimeout(navTimer)
  // 修复: 清理内容审核定时器，防止内存泄漏
  if (moderationTimer) clearTimeout(moderationTimer)
  // P1修复: 卸载时立即落盘未保存的草稿，防抖期间数据不丢
  flushDraft()
  if (draftTimer) clearInterval(draftTimer)
})

// L1: 字数统计 & 阅读时间估算
const readTimeEst = computed(() => {
  const len = form.contentText.length
  return len > 0 ? Math.max(1, Math.ceil(len / 400)) : 0
})

const goChoosePlate = () => Taro.navigateTo({ url: '/pages/choose-plate/index' })

// 图片上传
const images = ref<string[]>([])

const chooseImages = async () => {
  try {
    const res = await Taro.chooseImage({
      count: 9 - images.value.length,
      sizeType: ['compressed'],
      sourceType: ['album', 'camera'],
    })
    // 压缩图片
    const compressed: string[] = []
    for (const path of res.tempFilePaths) {
      try {
        const compressRes = await Taro.compressImage({
          src: path,
          quality: 80,
          compressedWidth: 1080,
        })
        compressed.push(compressRes.tempFilePath)
      } catch {
        compressed.push(path) // 压缩失败使用原图
      }
    }
    images.value = [...images.value, ...compressed]
  } catch { /* 用户取消 */ }
}

const removeImage = (index: number) => {
  images.value.splice(index, 1)
}

// Y1: 图片排序
const moveImage = (index: number, direction: -1 | 1) => {
  const newIndex = index + direction
  if (newIndex < 0 || newIndex >= images.value.length) return
  const temp = images.value[index]
  images.value[index] = images.value[newIndex]
  images.value[newIndex] = temp
}

const previewImage = (index: number) => {
  Taro.previewImage({
    urls: images.value,
    current: images.value[index],
  })
}

// P3-17: 视频选择
const chooseVideo = async () => {
  try {
    const res = await Taro.chooseVideo({
      sourceType: ['album', 'camera'],
      maxDuration: 60,
      compressed: true,
    })
    if (res.tempFilePath) {
      // 校验视频大小（限制50MB）
      if (res.size && res.size > 50 * 1024 * 1024) {
        Taro.showToast({ title: t('视频不能超过50MB'), icon: 'none' })
        return
      }
      videoFile.value = res.tempFilePath
      form.mediaType = 2
    }
  } catch { /* 用户取消 */ }
}

const removeVideo = () => {
  videoFile.value = ''
  videoUrl.value = ''
  form.mediaType = 0
}

const handleSubmit = async () => {
  if (!auth.isAuthenticated) { Taro.showToast({ title: t('请先登录'), icon: 'none' }); return }
  if (!form.title) { Taro.showToast({ title: t('请输入标题'), icon: 'none' }); return }
  // P2-4: 失物招领模板 — 组装结构化正文 + 类型化 contentType + 自动话题标签
  let submitForm = { ...form }
  if (lostFoundMode.value) {
    if (!lfItem.value.trim()) { Taro.showToast({ title: t('请填写物品名称'), icon: 'none' }); return }
    const typeLabel = lfType.value === 3 ? t('丢失') : t('捡到')
    const parts = [
      `【类型】${typeLabel}`,
      `【物品】${lfItem.value.trim()}`,
      lfDate.value ? `【日期】${lfDate.value}` : '',
      form.place ? `【地点】${form.place}` : '',
      form.contentText.trim() ? `【描述】${form.contentText.trim()}` : '',
    ].filter(Boolean)
    submitForm = {
      ...submitForm,
      title: `[${typeLabel}] ${lfItem.value.trim()}`.slice(0, 100),
      contentText: parts.join('\n'),
      contentType: lfType.value,
      topicTags: ['失物招领', typeLabel, ...topicTags.value.filter(t2 => t2 !== '失物招领' && t2 !== typeLabel)].slice(0, 5).join(','),
    }
  }
  if (!submitForm.contentText || !submitForm.contentText.trim()) { Taro.showToast({ title: t('请输入内容'), icon: 'none' }); return }
  if (submitForm.contentText.length > 5000) { Taro.showToast({ title: t('内容不能超过5000字'), icon: 'none' }); return }
  if (!submitForm.plateId) { Taro.showToast({ title: t('请选择板块'), icon: 'none' }); return }
  // 内容审核检查（异步版本确保词库已加载）
  const modResult = await moderatePostAsync(submitForm.title, submitForm.contentText, submitForm.topicTags)
  if (!modResult.passed) { Taro.showToast({ title: modResult.warning, icon: 'none', duration: 3000 }); return }
  submitting.value = true
  try {
    // 上传图片（如有）
    const imageUrls: string[] = []
    let uploadFailCount = 0
    for (const img of images.value) {
      try {
        const token = auth.accessToken
        if (!token) {
          Taro.showToast({ title: t('请先登录'), icon: 'none' })
          return
        }
        const uploadRes = await Taro.uploadFile({
          url: `${BASE_URL}/v1/upload/image`,
          filePath: img,
          name: 'file',
          header: { Authorization: `Bearer ${token}` },
        })
        let resData: { code?: number; data?: string }
        try { resData = JSON.parse(uploadRes.data) } catch { 
          uploadFailCount++
          continue 
        }
        if (resData.code === 200 && resData.data) imageUrls.push(resData.data)
        else uploadFailCount++
      } catch { 
        uploadFailCount++
      }
    }
    // P3-17: 上传视频（如有）
    if (videoFile.value) {
      try {
        const token = auth.accessToken
        if (!token) {
          Taro.showToast({ title: t('请先登录'), icon: 'none' })
          return
        }
        Taro.showLoading({ title: t('上传视频中...') })
        const uploadRes = await Taro.uploadFile({
          url: `${BASE_URL}/v1/upload/video`,
          filePath: videoFile.value,
          name: 'file',
          header: { Authorization: `Bearer ${token}` },
        })
        Taro.hideLoading()
        let resData: { code?: number; data?: string }
        try { resData = JSON.parse(uploadRes.data) } catch { 
          Taro.showToast({ title: t('视频上传失败'), icon: 'none' })
          return
        }
        if (resData.code === 200 && resData.data) {
          videoUrl.value = resData.data
        } else {
          Taro.showToast({ title: t('视频上传失败'), icon: 'none' })
          return
        }
      } catch {
        Taro.hideLoading()
        Taro.showToast({ title: t('视频上传失败'), icon: 'none' })
        return
      }
    }
    // P0修复: 如果有图片上传失败，提示用户
    if (uploadFailCount > 0 && imageUrls.length === 0 && images.value.length > 0) {
      Taro.showToast({ title: t('图片上传失败，请重试'), icon: 'none' })
      return
    }
    if (uploadFailCount > 0) {
      Taro.showToast({ title: `${uploadFailCount}张图片上传失败`, icon: 'none' })
    }
    await contentApi.publish({ ...submitForm, contentUrl: imageUrls.length > 0 ? JSON.stringify(imageUrls) : (videoUrl.value || ''), mediaUrls: videoUrl.value ? JSON.stringify([videoUrl.value]) : (imageUrls.length > 0 ? JSON.stringify(imageUrls) : ''), mediaType: videoFile.value ? 2 : (imageUrls.length > 0 ? 1 : 0) })
    // 发布成功后清除草稿
    try { Taro.removeStorageSync(DRAFT_KEY) } catch { /* ignore */ }
    Taro.showToast({ title: t('发布成功'), icon: 'success' })
    // M3修复: 存储timer ID以便卸载时清理
    navTimer = setTimeout(() => Taro.navigateBack(), 1000)
  } catch { Taro.showToast({ title: t('发布失败'), icon: 'none' }) } finally { submitting.value = false }
}
</script>

<style lang="scss">
.publish-page { min-height: 100vh; background: var(--bg-primary); }
.form { padding: 24rpx; }
.form__input { width: 100%; height: 80rpx; background: var(--bg-card); border-radius: 12rpx; padding: 0 24rpx; font-size: var(--fs-30); margin-bottom: 16rpx; }
.form__textarea { width: 100%; height: 300rpx; background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; font-size: var(--fs-28); margin-bottom: 16rpx; }
.form__plate { display: flex; justify-content: space-between; align-items: center; background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; font-size: var(--fs-28); color: var(--text-secondary); margin-bottom: 16rpx; }
/* P2-4: 失物招领模板 */
.form__lf { background: var(--bg-card); border-radius: 12rpx; padding: 24rpx; margin-bottom: 16rpx; display: flex; flex-direction: column; gap: 16rpx; }
.form__lf-types { display: flex; gap: 16rpx; }
.form__lf-type { flex: 1; justify-content: center; font-size: var(--fs-26); padding: 18rpx 0; border-radius: 12rpx; background: var(--bg-primary); color: var(--text-secondary); border: 2rpx solid transparent; }
.form__lf-type--lost { background: var(--danger-bg); color: var(--danger); border-color: var(--danger); font-weight: 600; }
.form__lf-type--found { background: var(--success-bg); color: var(--success); border-color: var(--success); font-weight: 600; }
.form__lf-input { height: 72rpx; background: var(--bg-primary); border-radius: 10rpx; padding: 0 24rpx; font-size: var(--fs-26); width: 100%; box-sizing: border-box; }
.form__lf-date { display: flex; align-items: center; color: var(--text-tertiary); }
.form__lf-date--filled { color: var(--text-primary); }
.form__images { margin-bottom: 16rpx; }
.form__images-grid { display: flex; flex-wrap: wrap; gap: 16rpx; }
.form__image-item { position: relative; width: 200rpx; height: 200rpx; }
.form__image-preview { width: 100%; height: 100%; border-radius: 12rpx; }
.form__image-remove { position: absolute; top: -8rpx; right: -8rpx; width: 40rpx; height: 40rpx; background: rgba(0,0,0,0.6); color: #fff; border-radius: 50%; font-size: var(--fs-28); display: flex; align-items: center; justify-content: center; }
.form__image-move { position: absolute; top: 50%; transform: translateY(-50%); width: 36rpx; height: 36rpx; background: rgba(0,0,0,0.5); color: #fff; border-radius: 50%; font-size: var(--fs-24); display: flex; align-items: center; justify-content: center; }
.form__image-move--left { left: 4rpx; }
.form__image-move--right { right: 4rpx; }
.form__image-index { position: absolute; bottom: 4rpx; left: 4rpx; background: rgba(0,0,0,0.5); color: #fff; font-size: var(--fs-18); padding: 2rpx 8rpx; display: inline-flex; align-items: center; border-radius: 4rpx; }
.form__image-add { width: 200rpx; height: 200rpx; background: var(--bg-card); border-radius: 12rpx; border: 2rpx dashed var(--separator); display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8rpx; }
.form__image-add-icon { font-size: var(--fs-48); color: var(--text-disabled); }
.form__image-add-text { font-size: var(--fs-22); color: var(--text-tertiary); }
/* P3-17: 视频上传 */
.form__video-add { border-color: var(--secondary-light); }
.form__video-item { position: relative; overflow: hidden; }
.form__images-count { font-size: var(--fs-22); color: var(--text-tertiary); margin-top: 8rpx; display: block; }
.form__topics { background: var(--bg-card); border-radius: 12rpx; padding: 20rpx 24rpx; margin-bottom: 16rpx; }
.form__topics-label { font-size: var(--fs-26); color: var(--text-tertiary); display: block; margin-bottom: 12rpx; }
.form__tags { display: flex; flex-wrap: wrap; gap: 12rpx; align-items: center; }
.form__tag { display: flex; align-items: center; gap: 4rpx; background: var(--accent-bg); border-radius: 20rpx; padding: 8rpx 20rpx; font-size: var(--fs-24); color: var(--accent); }
.form__tag-remove { font-size: var(--fs-28); color: var(--text-disabled); margin-left: 4rpx; }
.form__tag-input { flex: 1; min-width: 200rpx; height: 56rpx; font-size: var(--fs-24); color: var(--text-primary); background: var(--bg-primary); border-radius: 12rpx; padding: 0 16rpx; }
.form__draft-hint { display: flex; align-items: center; justify-content: space-between; background: var(--warning-bg); border-radius: 12rpx; padding: 16rpx 24rpx; font-size: var(--fs-26); color: var(--warning); margin-bottom: 16rpx; }
.form__draft-clear { color: var(--text-tertiary); font-size: var(--fs-24); padding: 4rpx 16rpx; }
.form__draft-status { text-align: right; font-size: var(--fs-22); color: var(--success); margin-bottom: 12rpx; }
.form__submit { width: 100%; height: 88rpx; background: var(--accent); color: #fff; border-radius: 44rpx; font-size: var(--fs-32); border: none; }
.form__submit[disabled] { background: #ccc; }
.form__word-count { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16rpx; }
.form__word-count-text { font-size: var(--fs-22); color: var(--text-tertiary); }
.form__word-count-text--over { color: var(--danger); font-weight: 600; }
.form__word-count-read { font-size: var(--fs-22); color: var(--accent); }
.form__moderation-warning { display: flex; align-items: flex-start; gap: 8rpx; background: var(--warning-bg); border: 1rpx solid #ffcc80; border-radius: 12rpx; padding: 16rpx 24rpx; margin-bottom: 16rpx; }
.form__moderation-icon { font-size: var(--fs-28); flex-shrink: 0; }
.form__moderation-text { font-size: var(--fs-24); color: var(--warning); flex: 1; line-height: 1.5; }
.form__anon-toggle { display: flex; justify-content: space-between; align-items: center; background: var(--bg-card); border-radius: 12rpx; padding: 20rpx 24rpx; margin-bottom: 16rpx; }
/* P1-12: 可见范围 */
.form__visible { display: flex; justify-content: space-between; align-items: center; background: var(--bg-card); border-radius: 12rpx; padding: 20rpx 24rpx; margin-bottom: 16rpx; }
.form__visible-label { font-size: var(--fs-28); color: var(--text-primary); }
.form__visible-opts { display: flex; gap: 12rpx; }
.form__visible-opt { font-size: var(--fs-24); color: var(--text-secondary); background: var(--bg-primary); padding: 8rpx 24rpx; border-radius: 24rpx; }
.form__visible-opt--active { color: #fff; background: var(--accent); font-weight: 600; }
/* P1-7: 草稿箱 */
.form__draftbox-bar { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16rpx; }
.form__draftbox-btn { font-size: var(--fs-26); color: var(--accent); }
.form__draftbox-save { font-size: var(--fs-24); color: var(--accent); background: var(--accent-bg); padding: 8rpx 20rpx; border-radius: 24rpx; }
.form__draftbox { background: var(--bg-card); border-radius: 12rpx; padding: 8rpx 24rpx; margin-bottom: 16rpx; }
.form__draftbox-empty { padding: 24rpx 0; text-align: center; font-size: var(--fs-24); color: var(--text-tertiary); }
.form__draftbox-item { display: flex; align-items: center; justify-content: space-between; padding: 20rpx 0; border-bottom: var(--hairline) solid var(--border-light); }
.form__draftbox-item:last-child { border-bottom: none; }
.form__draftbox-info { flex: 1; display: flex; flex-direction: column; gap: 4rpx; }
.form__draftbox-title { font-size: var(--fs-26); color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.form__draftbox-meta { font-size: var(--fs-20); color: var(--text-tertiary); }
.form__draftbox-delete { display: inline-flex; padding: 8rpx; color: var(--text-tertiary); }
.form__anon-label { font-size: var(--fs-28); color: var(--text-primary); }

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
