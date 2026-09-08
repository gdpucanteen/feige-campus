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
        <textarea v-model="form.contentText" class="cross-publish-page__textarea" :placeholder="t('分享有趣的学习和生活日常')" :auto-height="true" maxlength="1500" />
        <view class="cross-publish-page__upload-area">
          <view v-for="(img, i) in imageList" :key="i" class="cross-publish-page__upload-item">
            <image :src="img" mode="aspectFill" class="cross-publish-page__upload-img" />
            <text class="cross-publish-page__upload-del" @tap="imageList.splice(i, 1)">✕</text>
          </view>
          <view v-if="imageList.length < 9" class="cross-publish-page__upload-add" @tap="chooseImage">
            <text class="cross-publish-page__upload-add-icon">+</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 底部发布栏 -->
    <view class="cross-publish-page__bottom-bar">
      <view class="cross-publish-page__school-tag">
        <text>📍</text>
        <text>{{ schoolName || t('当前学校') }}</text>
      </view>
      <view class="cross-publish-page__publish-btn" :class="{ disabled: submitting }" @tap="onSubmit">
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

const { t } = useI18n()
const plateName = ref('')
const schoolName = ref('')
const submitting = ref(false)
const imageList = ref<string[]>([])

const form = reactive({
  contentText: '',
  plateId: 0,
})

useLoad((options) => {
  if (options?.plateId) form.plateId = parseInt(options.plateId)
  if (options?.plateName) { try { plateName.value = decodeURIComponent(options.plateName) } catch { plateName.value = options.plateName } }
})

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
  if (!form.contentText) { Taro.showToast({ title: t('请输入内容'), icon: 'none' }); return }
  submitting.value = true
  Taro.showLoading({ title: t('发布中...'), mask: true })
  try {
    // 上传图片
    const imgUrls: string[] = []
    for (const img of imageList.value) {
      const url = await ossApi.uploadImage(img, 'cross-school')
      imgUrls.push(url)
    }

    await contentApi.publish({
      plateId: String(form.plateId),
      contentText: form.contentText,
      // BUG-16修复: ContentPublishDTO 只有 mediaUrls(JSON数组字符串)/mediaType 字段，
      // 原先发 imageUrls/isCrossSchool 均被 Jackson 丢弃，已上传图片成为孤儿文件
      ...(imgUrls.length > 0 ? { mediaUrls: JSON.stringify(imgUrls), mediaType: 1 } : {}),
    })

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
.cross-publish-page { min-height: 100vh; background: #f5f8fc; padding-bottom: 140rpx; }
.cross-publish-page__content { padding: 0 24rpx; }
.cross-publish-page__plate-tip { display: flex; align-items: center; padding: 24rpx 8rpx 16rpx; font-size: 26rpx; color: #999; }
.cross-publish-page__plate-name { color: #007aff; font-weight: 600; margin: 0 8rpx; }
.cross-publish-page__plate-suffix { color: #999; }
.cross-publish-page__editor-card { background: #fff; border-radius: 24rpx; padding: 28rpx 24rpx; box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04); }
.cross-publish-page__textarea { width: 100%; min-height: 200rpx; font-size: 30rpx; line-height: 1.6; border: none; }
.cross-publish-page__upload-area { display: flex; flex-wrap: wrap; gap: 16rpx; margin-top: 20rpx; }
.cross-publish-page__upload-item { position: relative; width: 200rpx; height: 200rpx; }
.cross-publish-page__upload-img { width: 100%; height: 100%; border-radius: 12rpx; }
.cross-publish-page__upload-del { position: absolute; top: -10rpx; right: -10rpx; width: 40rpx; height: 40rpx; background: rgba(0,0,0,0.6); color: #fff; border-radius: 50%; text-align: center; line-height: 40rpx; font-size: 24rpx; }
.cross-publish-page__upload-add { width: 200rpx; height: 200rpx; border: 2rpx dashed #ddd; border-radius: 12rpx; display: flex; align-items: center; justify-content: center; }
.cross-publish-page__upload-add-icon { font-size: 64rpx; color: #ccc; }
.cross-publish-page__bottom-bar { position: fixed; bottom: 0; left: 0; right: 0; display: flex; align-items: center; justify-content: space-between; padding: 16rpx 24rpx; background: #fff; box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.cross-publish-page__school-tag { display: flex; align-items: center; gap: 8rpx; font-size: 26rpx; color: #666; }
.cross-publish-page__publish-btn { background: #4f46e5; color: #fff; padding: 16rpx 48rpx; border-radius: 36rpx; font-size: 30rpx; font-weight: 600; }
.cross-publish-page__publish-btn.disabled { opacity: 0.5; }
</style>
