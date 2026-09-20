<template>
  <view class="cross-publish-page">
    <CustomNavBar :title="t('跨校发帖')" show-back />

    <view class="cross-publish-page__content">
      <!-- 板块标识 -->
      <view v-if="plateName" class="cross-publish-page__plate-tip">
        <text>{{ t('发布到') }}</text>
        <text class="cross-publish-page__plate-name">#{{ plateName }}</text>
        <text class="cross-publish-page__plate-suffix">{{ t('·跨校可见') }}</text>
      </view>

      <!-- 内容编辑 -->
      <view class="cross-publish-page__editor-card">
        <!-- P1-12: 标题（后端 ContentPublishDTO.title 为 @NotBlank 必填，缺失会被 400 拒绝） -->
        <view class="cross-publish-page__title-wrap">
          <input
            v-model="form.title"
            class="cross-publish-page__title-input"
            :placeholder="t('标题（必填）')"
            :maxlength="TITLE_MAX_LENGTH"
            placeholder-class="cross-publish-page__placeholder"
          />
          <text class="cross-publish-page__title-count" :class="{ over: form.title.length > TITLE_MAX_LENGTH }">
            {{ form.title.length }}/{{ TITLE_MAX_LENGTH }}
          </text>
        </view>

        <textarea v-model="form.contentText" class="cross-publish-page__textarea" :placeholder="t('分享有趣的学习和生活日常')" :auto-height="true" maxlength="1500" />

        <!-- P1-12: 话题标签 — 逗号/井号分隔，映射后端 topicTags -->
        <view v-if="form.selectedTopics.length > 0" class="cross-publish-page__topic-chips">
          <view v-for="tag in form.selectedTopics" :key="tag" class="cross-publish-page__topic-chip t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="removeTopic(tag)">
            <text>#{{ tag }}</text>
            <view class="cross-publish-page__topic-chip-del fi fi--md fi-close" />
          </view>
        </view>
        <view class="cross-publish-page__topic-row">
          <input
            v-model="form.topicInput"
            class="cross-publish-page__topic-input"
            :placeholder="t('添加话题（逗号/井号分隔，最多5个）')"
            placeholder-class="cross-publish-page__placeholder"
            @confirm="addTopicFromInput"
          />
          <text class="cross-publish-page__topic-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="addTopicFromInput">{{ t('添加') }}</text>
        </view>
        <scroll-view v-if="hotTopics.length > 0" scroll-x class="cross-publish-page__hot-scroll" :show-scrollbar="false">
          <view class="cross-publish-page__hot-list">
            <text
              v-for="hot in hotTopics"
              :key="hot"
              :class="['cross-publish-page__hot-chip', { 'cross-publish-page__hot-chip--active': form.selectedTopics.includes(hot) }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="toggleHotTopic(hot)"># {{ hot }}</text>
          </view>
        </scroll-view>

        <view class="cross-publish-page__upload-area">
          <view v-for="(img, i) in imageList" :key="i" class="cross-publish-page__upload-item">
            <image :src="img" mode="aspectFill" class="cross-publish-page__upload-img" />
            <text class="cross-publish-page__upload-del t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="imageList.splice(i, 1)">✕</text>
          </view>
          <view v-if="imageList.length < 9" class="cross-publish-page__upload-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseImage">
            <text class="cross-publish-page__upload-add-icon">+</text>
          </view>
        </view>
      </view>

      <!-- P1-12: 发布选项 — 匿名开关 + 可见范围（后端 DTO 均已支持） -->
      <view class="cross-publish-page__options-card">
        <view class="cross-publish-page__option-row">
          <view class="cross-publish-page__option-label">
            <text class="cross-publish-page__option-name">{{ t('匿名发布') }}</text>
            <text class="cross-publish-page__option-desc">{{ t('以"匿名"身份展示（树洞模式）') }}</text>
          </view>
          <switch :checked="form.isAnonymous" color="#4f46e5" @change="onAnonymousChange" />
        </view>
        <view class="cross-publish-page__option-row">
          <view class="cross-publish-page__option-label">
            <text class="cross-publish-page__option-name">{{ t('可见范围') }}</text>
          </view>
          <view class="cross-publish-page__range-seg">
            <text
              :class="['cross-publish-page__range-item', { 'cross-publish-page__range-item--active': form.visibleRange === VISIBLE_RANGE.PUBLIC }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="setVisibleRange(VISIBLE_RANGE.PUBLIC)">{{ t('公开') }}</text>
            <text
              :class="['cross-publish-page__range-item', { 'cross-publish-page__range-item--active': form.visibleRange === VISIBLE_RANGE.SELF_ONLY }]"
              class="t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="setVisibleRange(VISIBLE_RANGE.SELF_ONLY)">{{ t('仅自己可见') }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 底部发布栏 -->
    <view class="cross-publish-page__bottom-bar">
      <view class="cross-publish-page__school-tag">
        <view class="fi fi--md fi-location" />
        <text>{{ schoolName || t('当前学校') }}</text>
      </view>
      <view class="cross-publish-page__publish-btn t-press" :class="{ disabled: submitting }" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="onSubmit">
        <text>{{ submitting ? t('发布中...') : t('发布') }}</text>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { contentApi, ossApi } from '@/services/api'
import { useI18n } from 'vue-i18n'
import {
  TITLE_MAX_LENGTH,
  VISIBLE_RANGE,
  validatePublishForm,
  buildPublishPayload,
  mergeTopicTags,
  removeTopicTag,
  type PublishFormState,
} from './publish-form'

const { t } = useI18n()
const plateName = ref('')
const schoolName = ref('')
const submitting = ref(false)
const imageList = ref<string[]>([])
/** P1-12: 热门话题建议（/v1/content/hot-topics，失败静默降级为纯手输） */
const hotTopics = ref<string[]>([])

const form = reactive<PublishFormState>({
  title: '',
  contentText: '',
  plateId: 0,
  topicInput: '',
  selectedTopics: [],
  isAnonymous: false,
  visibleRange: VISIBLE_RANGE.PUBLIC,
})

useLoad((options) => {
  if (options?.plateId) form.plateId = parseInt(options.plateId)
  if (options?.plateName) { try { plateName.value = decodeURIComponent(options.plateName) } catch { plateName.value = options.plateName } }
  loadHotTopics()
})

const loadHotTopics = () => {
  contentApi.getHotTopics(8).then((list) => {
    hotTopics.value = (list || []).filter((x) => typeof x === 'string' && x)
  }).catch(() => { /* 热门话题拉取失败不阻断发帖 */ })
}

const addTopicFromInput = () => {
  form.selectedTopics = mergeTopicTags(form.selectedTopics, form.topicInput)
  form.topicInput = ''
}

const removeTopic = (tag: string) => {
  form.selectedTopics = removeTopicTag(form.selectedTopics, tag)
}

const toggleHotTopic = (tag: string) => {
  form.selectedTopics = form.selectedTopics.includes(tag)
    ? removeTopicTag(form.selectedTopics, tag)
    : mergeTopicTags(form.selectedTopics, tag)
}

const onAnonymousChange = (e: Event) => {
  const value = (e as unknown as { detail?: { value?: boolean } } | null)?.detail?.value
  form.isAnonymous = !!value
}

const setVisibleRange = (range: number) => {
  form.visibleRange = range
}

const chooseImage = () => {
  Taro.chooseImage({
    count: 9 - imageList.value.length,
    sizeType: ['compressed'],
    sourceType: ['album', 'camera'],
    success: (res) => {
      imageList.value = [...imageList.value, ...res.tempFilePaths]
    }
  })
}

const onSubmit = async () => {
  // P1-12: 标题必填（后端 @NotBlank），内容必填 — 前置校验避免无意义上传
  const validation = validatePublishForm(form)
  if (!validation.ok) {
    Taro.showToast({ title: t(validation.message || '请完善内容'), icon: 'none' })
    return
  }
  submitting.value = true
  Taro.showLoading({ title: t('发布中...'), mask: true })
  try {
    // 上传图片
    const imgUrls: string[] = []
    for (const img of imageList.value) {
      const url = await ossApi.uploadImage(img, 'cross-school')
      imgUrls.push(url)
    }

    // P1-12: 标题/话题标签/匿名/可见范围 — 与 ContentPublishDTO 契约对齐
    await contentApi.publish(buildPublishPayload(form, imgUrls))

    Taro.showToast({ title: t('发布成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1500)
  } catch (e: unknown) {
    Taro.showToast({ title: (e as Error)?.message || t('发布失败'), icon: 'none' })
  } finally {
    submitting.value = false
    Taro.hideLoading()
  }
}
</script>

<style lang="scss">
.cross-publish-page { min-height: 100vh; background: var(--bg-primary); padding-bottom: 140rpx; }
.cross-publish-page__content { padding: 0 24rpx; }
.cross-publish-page__plate-tip { display: flex; align-items: center; padding: 24rpx 8rpx 16rpx; font-size: var(--fs-26); color: var(--text-tertiary); }
.cross-publish-page__plate-name { color: var(--info); font-weight: 600; margin: 0 8rpx; }
.cross-publish-page__plate-suffix { color: var(--text-tertiary); }
.cross-publish-page__editor-card { background: var(--bg-card); border-radius: 24rpx; padding: 28rpx 24rpx; box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04); }
.cross-publish-page__title-wrap { display: flex; align-items: center; border-bottom: 1rpx solid var(--border-light); padding-bottom: 16rpx; }
.cross-publish-page__title-input { flex: 1; font-size: var(--fs-34); font-weight: 600; color: var(--text-primary); }
.cross-publish-page__title-count { font-size: var(--fs-22); color: var(--text-disabled); &.over { color: var(--danger); } }
.cross-publish-page__placeholder { color: var(--text-tertiary); }
.cross-publish-page__textarea { width: 100%; min-height: 200rpx; font-size: var(--fs-30); line-height: 1.6; border: none; margin-top: 16rpx; }
.cross-publish-page__topic-chips { display: flex; flex-wrap: wrap; gap: 12rpx; margin-top: 8rpx; }
.cross-publish-page__topic-chip { display: inline-flex; align-items: center; gap: 8rpx; background: var(--accent-bg); color: var(--accent); font-size: var(--fs-24); padding: 8rpx 20rpx; border-radius: 24rpx; }
.cross-publish-page__topic-chip-del { font-size: var(--fs-20); color: var(--accent-light); }
.cross-publish-page__topic-row { display: flex; align-items: center; margin-top: 16rpx; }
.cross-publish-page__topic-input { flex: 1; font-size: var(--fs-26); color: var(--text-secondary); }
.cross-publish-page__topic-add { font-size: var(--fs-26); color: var(--accent); padding: 8rpx 0 8rpx 24rpx; }
.cross-publish-page__hot-scroll { margin-top: 16rpx; white-space: nowrap; }
.cross-publish-page__hot-list { display: inline-flex; gap: 12rpx; }
.cross-publish-page__hot-chip { font-size: var(--fs-24); color: var(--text-secondary); background: var(--bg-primary); padding: 8rpx 20rpx; border-radius: 24rpx; }
.cross-publish-page__hot-chip--active { color: var(--accent); background: var(--accent-bg); }
.cross-publish-page__upload-area { display: flex; flex-wrap: wrap; gap: 16rpx; margin-top: 20rpx; }
.cross-publish-page__upload-item { position: relative; width: 200rpx; height: 200rpx; }
.cross-publish-page__upload-img { width: 100%; height: 100%; border-radius: 12rpx; }
.cross-publish-page__upload-del { position: absolute; top: -10rpx; right: -10rpx; width: 40rpx; height: 40rpx; background: rgba(0,0,0,0.6); color: #fff; border-radius: 50%; text-align: center; line-height: 40rpx; font-size: var(--fs-24); }
.cross-publish-page__upload-add { width: 200rpx; height: 200rpx; border: 2rpx dashed var(--separator); border-radius: 12rpx; display: flex; align-items: center; justify-content: center; }
.cross-publish-page__upload-add-icon { font-size: var(--fs-64); color: var(--text-disabled); }
.cross-publish-page__options-card { background: var(--bg-card); border-radius: 24rpx; padding: 8rpx 24rpx; margin-top: 24rpx; box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04); }
.cross-publish-page__option-row { display: flex; align-items: center; justify-content: space-between; padding: 24rpx 0; & + & { border-top: 1rpx solid var(--separator); } }
.cross-publish-page__option-label { display: flex; flex-direction: column; gap: 4rpx; }
.cross-publish-page__option-name { font-size: var(--fs-28); color: var(--text-primary); }
.cross-publish-page__option-desc { font-size: var(--fs-22); color: var(--text-tertiary); }
.cross-publish-page__range-seg { display: flex; background: var(--bg-primary); border-radius: 28rpx; padding: 4rpx; }
.cross-publish-page__range-item { font-size: var(--fs-24); color: var(--text-tertiary); padding: 10rpx 24rpx; border-radius: 24rpx; }
.cross-publish-page__range-item--active { background: var(--accent); color: #fff; }
.cross-publish-page__bottom-bar { position: fixed; bottom: 0; left: 0; right: 0; display: flex; align-items: center; justify-content: space-between; padding: 16rpx 24rpx; background: var(--bg-card); box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.cross-publish-page__school-tag { display: flex; align-items: center; gap: 8rpx; font-size: var(--fs-26); color: var(--text-secondary); }
.cross-publish-page__publish-btn { background: var(--accent); color: #fff; padding: 16rpx 48rpx; border-radius: 36rpx; font-size: var(--fs-30); font-weight: 600; }
.cross-publish-page__publish-btn.disabled { opacity: 0.5; }
</style>
