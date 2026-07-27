<template>
  <view class="poster-page">
    <CustomNavBar :title="t('分享海报')" show-back />

    <!-- 海报区域 -->
    <view class="poster-page__poster">
      <!-- 顶部背景 -->
      <view class="poster-page__header">
        <text class="poster-page__source-label">来自{{ categoryName }}</text>

        <view class="poster-page__object-box">
          <image class="poster-page__object-img" :src="ratingObject.objectImage || ''" mode="aspectFill" />
          <view class="poster-page__object-detail">
            <text class="poster-page__object-title">{{ ratingObject.objectName }}</text>
            <view class="poster-page__school-badge">
              <text class="poster-page__school-text">{{ schoolName }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- 评分卡片 -->
      <view class="poster-page__score-card">
        <view class="poster-page__score-area">
          <view class="poster-page__score-left">
            <text class="poster-page__score-number">{{ ratingObject.averageScore || '0.0' }}</text>
            <text class="poster-page__score-label">{{ ratingObject.ratingCount || 0 }}人评分</text>
          </view>
          <view class="poster-page__score-right">
            <view v-for="(row, i) in scoreDistribution" :key="i" class="poster-page__dist-row">
              <text class="poster-page__star-icon">{{ row.stars }}</text>
              <view class="poster-page__bar-bg">
                <view class="poster-page__bar-active" :style="{ width: row.percentage + '%' }" />
              </view>
            </view>
          </view>
        </view>

        <!-- 热门评价 -->
        <view v-if="topComment" class="poster-page__comment-section">
          <text class="poster-page__comment-label">{{ t('热门评价') }}</text>
          <text class="poster-page__comment-text">"{{ topComment }}"</text>
        </view>
      </view>

      <!-- 底部二维码 -->
      <view class="poster-page__footer">
        <view class="poster-page__qrcode-box">
          <canvas canvas-id="qrcode" class="poster-page__qrcode-canvas" />
        </view>
        <view class="poster-page__footer-text">
          <text class="poster-page__app-name">{{ t('肥哥校园') }}</text>
          <text class="poster-page__slogan">{{ t('扫码查看更多评价') }}</text>
        </view>
      </view>
    </view>

    <!-- 保存按钮 -->
    <view class="poster-page__actions">
      <button class="poster-page__save-btn" :loading="saving" @tap="savePoster">{{ t('保存海报') }}</button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad, useReady } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { ratingApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
const saving = ref(false)
const categoryName = ref('课程评价')
const schoolName = ref('肥哥校园')
const topComment = ref('')

const ratingObject = reactive({
  objectId: 0,
  objectName: '',
  objectImage: '',
  averageScore: 0,
  ratingCount: 0,
})

const scoreDistribution = ref([
  { stars: '★★★★★', percentage: 60 },
  { stars: '★★★★', percentage: 20 },
  { stars: '★★★', percentage: 10 },
  { stars: '★★', percentage: 5 },
  { stars: '★', percentage: 5 },
])

useLoad(async (options) => {
  if (options?.objectId) {
    ratingObject.objectId = parseInt(options.objectId)
    if (options?.categoryName) { try { categoryName.value = decodeURIComponent(options.categoryName) } catch { categoryName.value = options.categoryName } }
    await loadDetail()
  }
})

useReady(() => {
  // 绘制二维码
  drawQrCode()
})

const loadDetail = async () => {
  if (!ratingObject.objectId) return
  try {
    const res = await ratingApi.objectDetail(ratingObject.objectId) as Record<string, any>
    if (res) {
      ratingObject.objectName = res.objectName || ''
      ratingObject.objectImage = res.objectImage || ''
      ratingObject.averageScore = res.averageScore || 0
      ratingObject.ratingCount = res.ratingCount || 0
      if (res.scoreDistribution) {
        scoreDistribution.value = res.scoreDistribution
      }
      if (res.topComment) {
        topComment.value = res.topComment
      }
    }
  } catch (e) {
    console.warn('加载评分详情失败', e)
  }
}

const drawQrCode = async () => {
  // D14修复: 使用真实二维码生成服务下载二维码图片并绘制到 canvas
  const shareUrl = `https://feige-campus.com/rating/${ratingObject.objectId}`
  const qrApiUrl = `https://api.qrserver.com/v1/create-qr-code/?size=120x120&data=${encodeURIComponent(shareUrl)}`
  const ctx = Taro.createCanvasContext('qrcode')
  try {
    // 下载二维码图片
    const downloadRes = await Taro.downloadFile({ url: qrApiUrl })
    if (downloadRes.statusCode === 200) {
      // 先绘制白色背景
      ctx.setFillStyle('#fff')
      ctx.fillRect(0, 0, 120, 120)
      // 绘制二维码图片
      ctx.drawImage(downloadRes.tempFilePath, 0, 0, 120, 120)
      ctx.draw()
    } else {
      throw new Error('下载二维码失败')
    }
  } catch (e) {
    console.warn('二维码下载失败，使用降级方案', e)
    // 降级方案：绘制带提示的占位图
    ctx.setFillStyle('#f5f5f5')
    ctx.fillRect(0, 0, 120, 120)
    ctx.setFillStyle('#999')
    ctx.setFontSize(12)
    ctx.setTextAlign('center')
    ctx.fillText('扫码查看', 60, 60)
    ctx.draw()
  }
}

const savePoster = () => {
  if (saving.value) return
  saving.value = true
  Taro.canvasToTempFilePath({
    canvasId: 'qrcode',
    success: (res) => {
      Taro.saveImageToPhotosAlbum({
        filePath: res.tempFilePath,
        success: () => {
          Taro.showToast({ title: t('保存成功'), icon: 'success' })
        },
        fail: () => {
          Taro.showToast({ title: t('保存失败，请检查权限'), icon: 'none' })
        },
        complete: () => {
          saving.value = false
        }
      })
    },
    fail: () => {
      Taro.showToast({ title: t('生成海报失败'), icon: 'none' })
      saving.value = false
    }
  })
}
</script>

<style lang="scss">
.poster-page { min-height: 100vh; background: #f5f5f5; padding-bottom: 140rpx; }
.poster-page__poster { margin: 24rpx; border-radius: 24rpx; overflow: hidden; box-shadow: 0 8rpx 32rpx rgba(0,0,0,0.1); }
.poster-page__header { background: linear-gradient(135deg, #4f46e5, #7c3aed); padding: 40rpx 32rpx; }
.poster-page__source-label { font-size: 24rpx; color: rgba(255,255,255,0.7); display: block; margin-bottom: 20rpx; }
.poster-page__object-box { display: flex; align-items: center; gap: 20rpx; }
.poster-page__object-img { width: 120rpx; height: 120rpx; border-radius: 16rpx; background: rgba(255,255,255,0.2); }
.poster-page__object-detail { flex: 1; }
.poster-page__object-title { font-size: 36rpx; font-weight: 700; color: #fff; display: block; }
.poster-page__school-badge { display: inline-block; background: rgba(255,255,255,0.2); border-radius: 8rpx; padding: 4rpx 16rpx; margin-top: 8rpx; }
.poster-page__school-text { font-size: 22rpx; color: #fff; }
.poster-page__score-card { background: #fff; padding: 32rpx; }
.poster-page__score-area { display: flex; gap: 32rpx; }
.poster-page__score-left { text-align: center; }
.poster-page__score-number { font-size: 72rpx; font-weight: 700; color: #FF9500; display: block; }
.poster-page__score-label { font-size: 24rpx; color: #999; }
.poster-page__score-right { flex: 1; }
.poster-page__dist-row { display: flex; align-items: center; gap: 8rpx; margin-bottom: 6rpx; }
.poster-page__star-icon { font-size: 20rpx; color: #FF9500; width: 120rpx; }
.poster-page__bar-bg { flex: 1; height: 12rpx; background: #f0f0f0; border-radius: 6rpx; }
.poster-page__bar-active { height: 100%; background: #FF9500; border-radius: 6rpx; }
.poster-page__comment-section { margin-top: 32rpx; padding-top: 24rpx; border-top: 1rpx solid #f0f0f0; }
.poster-page__comment-label { font-size: 26rpx; font-weight: 600; color: #333; display: block; margin-bottom: 12rpx; }
.poster-page__comment-text { font-size: 28rpx; color: #666; line-height: 1.6; font-style: italic; }
.poster-page__footer { background: #fff; padding: 32rpx; display: flex; align-items: center; gap: 20rpx; border-top: 1rpx solid #f0f0f0; }
.poster-page__qrcode-box { width: 120rpx; height: 120rpx; }
.poster-page__qrcode-canvas { width: 120rpx; height: 120rpx; }
.poster-page__footer-text { }
.poster-page__app-name { font-size: 32rpx; font-weight: 700; color: #333; display: block; }
.poster-page__slogan { font-size: 24rpx; color: #999; }
.poster-page__actions { position: fixed; bottom: 0; left: 0; right: 0; padding: 24rpx; background: #fff; box-shadow: 0 -4rpx 16rpx rgba(0,0,0,0.06); }
.poster-page__save-btn { width: 100%; height: 88rpx; background: #4f46e5; color: #fff; border-radius: 44rpx; font-size: 32rpx; border: none; }
</style>
