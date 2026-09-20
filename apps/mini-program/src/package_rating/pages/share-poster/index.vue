<template>
  <view class="poster-page">
    <CustomNavBar :title="t('分享海报')" show-back />

    <!-- 海报预览（WXML 渲染） -->
    <view class="poster-page__poster">
      <!-- 顶部背景 -->
      <view class="poster-page__header">
        <text class="poster-page__source-label">{{ t('来自') }}{{ categoryName }}</text>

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
            <text class="poster-page__score-label">{{ ratingObject.ratingCount || 0 }}{{ t('人评分') }}</text>
          </view>
          <view v-if="scoreDistribution.length > 0" class="poster-page__score-right">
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
          <image v-if="qrCodePath" class="poster-page__qrcode-img" :src="qrCodePath" mode="aspectFit" />
          <view v-else class="poster-page__qrcode-placeholder">
            <text class="poster-page__qrcode-loading">{{ loadingQr ? t('加载中...') : t('二维码') }}</text>
          </view>
        </view>
        <view class="poster-page__footer-text">
          <text class="poster-page__app-name">{{ t('肥哥校园') }}</text>
          <text class="poster-page__slogan">{{ t('扫码查看更多评价') }}</text>
        </view>
      </view>
    </view>

    <!-- T7.3修复: 隐藏的全量海报画布（Canvas 2D API）用于保存导出 -->
    <canvas
      id="posterCanvas"
      type="2d"
      class="poster-page__export-canvas"
      :style="{ width: POSTER_W + 'px', height: POSTER_H + 'px' }"
    />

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
import { BASE_URL } from '@/services/api/core'
import { useAuthStoreInjected } from '@/stores/auth'

const { t } = useI18n()
const saving = ref(false)
const loadingQr = ref(false)
const qrCodePath = ref('')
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

// BUG-38修复: 后端 RatingObject 从不返回 scoreDistribution/topComment（原 if 永假，
// 海报永远渲染写死的 60/20/10/5/5 伪造分布）。改为空数组起步，
// 由评价列表（scoreList）的真实分数统计分布；无数据则整块隐藏，绝不再展示不实数据。
const scoreDistribution = ref<Array<{ stars: string; percentage: number }>>([])

/** 将 0-10 分制折算为五星分布（>=9→5星, >=7→4星, >=5→3星, >=3→2星, 其余1星） */
const buildDistribution = (scores: Array<{ score?: number }>) => {
  const total = scores.length
  if (total === 0) return []
  const buckets = [0, 0, 0, 0, 0] // [5星,4星,3星,2星,1星]
  for (const s of scores) {
    const v = Number(s?.score) || 0
    if (v >= 9) buckets[0]++
    else if (v >= 7) buckets[1]++
    else if (v >= 5) buckets[2]++
    else if (v >= 3) buckets[3]++
    else buckets[4]++
  }
  const starsList = ['★★★★★', '★★★★', '★★★', '★★', '★']
  return buckets.map((count, i) => ({
    stars: starsList[i],
    percentage: Math.round((count / total) * 100),
  }))
}

// T7.3修复: 海报画布尺寸（750x1200，接近 5:8 竖版海报）
const POSTER_W = 750
const POSTER_H = 1200

/** Taro 小程序 Canvas 2D 节点类型（环境无 DOM Canvas，需自定义） */
interface TaroCanvasNode {
  width: number
  height: number
  getContext(ctxType: '2d'): CanvasRenderingContext2D
  createImage(): HTMLImageElement
}

// Canvas 2D 节点引用
let canvasNode: TaroCanvasNode | null = null
let canvasCtx: CanvasRenderingContext2D | null = null

useLoad(async (options) => {
  if (options?.objectId) {
    ratingObject.objectId = parseInt(options.objectId)
    if (options?.categoryName) {
      try { categoryName.value = decodeURIComponent(options.categoryName) } catch { categoryName.value = options.categoryName }
    }
    await loadDetail()
  }
})

useReady(() => {
  initCanvas()
})

// T7.3修复: 初始化 Canvas 2D
const initCanvas = () => {
  const query = Taro.createSelectorQuery()
  query.select('#posterCanvas').fields({ node: true, size: true }).exec((res) => {
    if (res && res[0] && res[0].node) {
      canvasNode = res[0].node as TaroCanvasNode
      const ctx = canvasNode.getContext('2d')
      if (!ctx) return
      canvasCtx = ctx
      // 设置 canvas 实际像素尺寸（考虑 dpr）
      const dpr = Taro.getSystemInfoSync().pixelRatio || 2
      canvasNode.width = POSTER_W * dpr
      canvasNode.height = POSTER_H * dpr
      ctx.scale(dpr, dpr)
    }
  })
}

const loadDetail = async () => {
  if (!ratingObject.objectId) return
  try {
    const res = await ratingApi.objectDetail(ratingObject.objectId) as Record<string, unknown>
    if (res) {
      ratingObject.objectName = (res.objectName as string) || ''
      ratingObject.objectImage = (res.objectImage as string) || ''
      ratingObject.averageScore = (res.averageScore as number) || 0
      ratingObject.ratingCount = (res.ratingCount as number) || 0
    }
    // BUG-38修复: 从真实评价列表统计分布与热门评价（后端无 scoreDistribution/topComment 字段）
    try {
      const scores = await ratingApi.scoreList(ratingObject.objectId) as unknown as Array<{ score?: number; comment?: string; likeCount?: number }>
      if (Array.isArray(scores)) {
        scoreDistribution.value = buildDistribution(scores)
        const commented = scores
          .filter((s) => s?.comment && String(s.comment).trim())
          .sort((a, b) => (Number(b?.likeCount) || 0) - (Number(a?.likeCount) || 0))
        topComment.value = commented[0]?.comment ? String(commented[0].comment).trim() : ''
      }
    } catch (e) {
      console.warn('加载评价列表失败', e)
    }
    // 加载详情后下载小程序码
    await downloadWxacode()
  } catch (e) {
    console.warn('加载评分详情失败', e)
  }
}

// T7.3修复: 使用 wxacode API 替代境外第三方二维码服务
const downloadWxacode = async () => {
  if (!ratingObject.objectId) return
  loadingQr.value = true
  try {
    // 构造 wxacode 请求 URL
    const scene = `oid=${ratingObject.objectId}`
    const page = 'package_rating/pages/object-detail/index'
    const url = `${BASE_URL}/v1/wx/wxacode?scene=${encodeURIComponent(scene)}&page=${encodeURIComponent(page)}&width=280`

    // 从 auth storage 获取 token（存储在 feige-auth JSON 中）
    const token = useAuthStoreInjected().accessToken || ''
    const downloadRes = await Taro.downloadFile({
      url,
      header: token ? { Authorization: `Bearer ${token}` } : {},
    })

    if (downloadRes.statusCode === 200) {
      qrCodePath.value = downloadRes.tempFilePath
    } else {
      console.warn('wxacode 下载失败，状态码:', downloadRes.statusCode)
    }
  } catch (e) {
    console.warn('小程序码下载失败', e)
  } finally {
    loadingQr.value = false
  }
}

// T7.3修复: Canvas 2D 全量海报合成
const composePoster = async (): Promise<string | null> => {
  if (!canvasNode || !canvasCtx) return null

  const node = canvasNode
  const ctx = canvasCtx
  const W = POSTER_W
  const H = POSTER_H

  // 1. 绘制背景
  ctx.fillStyle = '#f5f5f5'
  ctx.fillRect(0, 0, W, H)

  // 2. 绘制顶部渐变背景
  const gradient = ctx.createLinearGradient(0, 0, W, 300)
  gradient.addColorStop(0, '#4f46e5')
  gradient.addColorStop(1, '#7c3aed')
  ctx.fillStyle = gradient
  ctx.fillRect(0, 0, W, 300)

  // 3. 来源标签
  ctx.fillStyle = 'rgba(255, 255, 255, 0.7)'
  ctx.font = '24px sans-serif'
  ctx.fillText(`${t('来自')}${categoryName.value}`, 32, 50)

  // 4. 对象图片
  if (ratingObject.objectImage) {
    try {
      const img = node.createImage()
      img.src = ratingObject.objectImage
      await new Promise((resolve, reject) => {
        img.onload = resolve
        img.onerror = reject
        setTimeout(reject, 5000) // 5s 超时
      })
      // 圆角图片
      ctx.save()
      ctx.beginPath()
      ctx.arc(80, 130, 60, 0, 2 * Math.PI)
      ctx.clip()
      ctx.drawImage(img, 20, 70, 120, 120)
      ctx.restore()
    } catch {
      // 图片加载失败，画占位圆
      ctx.fillStyle = 'rgba(255, 255, 255, 0.2)'
      ctx.beginPath()
      ctx.arc(80, 130, 60, 0, 2 * Math.PI)
      ctx.fill()
    }
  }

  // 5. 对象名称
  ctx.fillStyle = '#ffffff'
  ctx.font = 'bold 36px sans-serif'
  ctx.fillText(ratingObject.objectName || '', 160, 120)

  // 6. 学校标签
  ctx.fillStyle = 'rgba(255, 255, 255, 0.2)'
  ctx.fillRect(160, 140, ctx.measureText(schoolName.value).width + 32, 32)
  ctx.fillStyle = '#ffffff'
  ctx.font = '22px sans-serif'
  ctx.fillText(schoolName.value, 176, 162)

  // 7. 白色评分卡片背景
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 300, W, 500)

  // 8. 评分数字
  ctx.fillStyle = '#FF9500'
  ctx.font = 'bold 72px sans-serif'
  ctx.fillText(String(ratingObject.averageScore || '0.0'), 32, 400)
  ctx.fillStyle = '#999999'
  ctx.font = '24px sans-serif'
  ctx.fillText(`${ratingObject.ratingCount || 0}${t('人评分')}`, 32, 430)

  // 9. 评分分布条
  const barStartY = 360
  const barStartX = 280
  scoreDistribution.value.forEach((row, i) => {
    const y = barStartY + i * 36
    ctx.fillStyle = '#FF9500'
    ctx.font = '20px sans-serif'
    ctx.fillText(row.stars, barStartX, y)
    // 背景
    ctx.fillStyle = '#f0f0f0'
    ctx.fillRect(barStartX + 130, y - 16, W - barStartX - 162, 12)
    // 活跃
    ctx.fillStyle = '#FF9500'
    ctx.fillRect(barStartX + 130, y - 16, (W - barStartX - 162) * (row.percentage / 100), 12)
  })

  // 10. 热门评价
  if (topComment.value) {
    ctx.fillStyle = '#333333'
    ctx.font = 'bold 26px sans-serif'
    ctx.fillText(t('热门评价'), 32, 580)
    ctx.fillStyle = '#666666'
    ctx.font = '28px sans-serif'
    // 截断长文本
    const comment = topComment.value.length > 40
      ? topComment.value.substring(0, 40) + '...'
      : topComment.value
    ctx.fillText(`"${comment}"`, 32, 620)
  }

  // 11. 底部区域
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 800, W, 200)

  // 分割线
  ctx.fillStyle = '#f0f0f0'
  ctx.fillRect(0, 800, W, 1)

  // 12. 二维码
  if (qrCodePath.value) {
    try {
      const qrImg = node.createImage()
      qrImg.src = qrCodePath.value
      await new Promise((resolve, reject) => {
        qrImg.onload = resolve
        qrImg.onerror = reject
        setTimeout(reject, 5000)
      })
      ctx.drawImage(qrImg, 32, 830, 140, 140)
    } catch {
      drawQrPlaceholder(ctx, 32, 830, 140)
    }
  } else {
    drawQrPlaceholder(ctx, 32, 830, 140)
  }

  // 13. 底部文字
  ctx.fillStyle = '#333333'
  ctx.font = 'bold 32px sans-serif'
  ctx.fillText(t('肥哥校园'), 200, 880)
  ctx.fillStyle = '#999999'
  ctx.font = '24px sans-serif'
  ctx.fillText(t('扫码查看更多评价'), 200, 920)

  // 14. 底部品牌色条
  ctx.fillStyle = '#4f46e5'
  ctx.fillRect(0, H - 8, W, 8)

  // 导出为临时文件
  return new Promise((resolve, reject) => {
    Taro.canvasToTempFilePath({
      canvas: node as unknown as Parameters<typeof Taro.canvasToTempFilePath>[0]['canvas'],
      width: POSTER_W,
      height: POSTER_H,
      destWidth: POSTER_W * 2,
      destHeight: POSTER_H * 2,
      fileType: 'png',
      quality: 1,
      success: (res: { tempFilePath: string }) => resolve(res.tempFilePath),
      fail: reject,
    })
  })
}

const drawQrPlaceholder = (ctx: CanvasRenderingContext2D, x: number, y: number, size: number) => {
  ctx.fillStyle = '#f5f5f5'
  ctx.fillRect(x, y, size, size)
  ctx.fillStyle = '#999999'
  ctx.font = '14px sans-serif'
  ctx.fillText(t('扫码查看'), x + size / 2 - 28, y + size / 2)
}

// T7.3修复: 保存全量海报（非仅二维码）
const savePoster = async () => {
  if (saving.value) return
  saving.value = true

  try {
    // 确保画布已初始化
    if (!canvasNode) {
      initCanvas()
      await new Promise(resolve => setTimeout(resolve, 500))
    }

    const tempFilePath = await composePoster()
    if (!tempFilePath) {
      throw new Error('海报合成失败')
    }

    // 保存到相册
    await new Promise<void>((resolve, reject) => {
      Taro.saveImageToPhotosAlbum({
        filePath: tempFilePath,
        success: () => resolve(),
        fail: (err) => {
          // 权限被拒
          if (err.errMsg?.includes('auth deny')) {
            Taro.showModal({
              title: t('提示'),
              content: t('需要相册权限才能保存海报，请在设置中开启'),
              confirmText: t('去设置'),
              success: (res) => {
                if (res.confirm) {
                  Taro.openSetting()
                }
              },
            })
          }
          reject(err)
        },
      })
    })

    Taro.showToast({ title: t('保存成功'), icon: 'success' })
  } catch (e) {
    console.warn('保存海报失败', e)
    Taro.showToast({ title: t('保存失败'), icon: 'none' })
  } finally {
    saving.value = false
  }
}
</script>

<style lang="scss">
.poster-page {
  min-height: 100vh;
  background: var(--bg-primary, #f5f5f5);
  padding-bottom: 140rpx;
}

.poster-page__poster {
  margin: 24rpx;
  border-radius: var(--radius-lg, 16rpx);
  overflow: hidden;
  box-shadow: 0 8rpx 32rpx rgba(0, 0, 0, 0.1);
}

.poster-page__header {
  background: linear-gradient(135deg, var(--accent, var(--accent)), var(--secondary));
  padding: 40rpx 32rpx;
}

.poster-page__source-label {
  font-size: var(--fs-24);
  color: rgba(255, 255, 255, 0.7);
  display: block;
  margin-bottom: 20rpx;
}

.poster-page__object-box {
  display: flex;
  align-items: center;
  gap: 20rpx;
}

.poster-page__object-img {
  width: 120rpx;
  height: 120rpx;
  border-radius: var(--radius-md, 12rpx);
  background: rgba(255, 255, 255, 0.2);
}

.poster-page__object-detail {
  flex: 1;
}

.poster-page__object-title {
  font-size: var(--fs-36);
  font-weight: 700;
  color: #fff;
  display: block;
}

.poster-page__school-badge {
  display: inline-block;
  background: rgba(255, 255, 255, 0.2);
  border-radius: var(--radius-sm, 8rpx);
  padding: 4rpx 16rpx;
  margin-top: 8rpx;
}

.poster-page__school-text {
  font-size: var(--fs-22);
  color: #fff;
}

.poster-page__score-card {
  background: var(--bg-card, #fff);
  padding: 32rpx;
}

.poster-page__score-area {
  display: flex;
  gap: 32rpx;
}

.poster-page__score-left {
  text-align: center;
}

.poster-page__score-number {
  font-size: var(--fs-72);
  font-weight: 700;
  color: var(--star);
  display: block;
}

.poster-page__score-label {
  font-size: var(--fs-24);
  color: var(--text-tertiary, #999);
}

.poster-page__score-right {
  flex: 1;
}

.poster-page__dist-row {
  display: flex;
  align-items: center;
  gap: 8rpx;
  margin-bottom: 6rpx;
}

.poster-page__star-icon {
  font-size: var(--fs-20);
  color: var(--star);
  width: 120rpx;
}

.poster-page__bar-bg {
  flex: 1;
  height: 12rpx;
  background: var(--border-light);
  border-radius: 6rpx;
}

.poster-page__bar-active {
  height: 100%;
  background: var(--star);
  border-radius: 6rpx;
}

.poster-page__comment-section {
  margin-top: 32rpx;
  padding-top: 24rpx;
  border-top: 1rpx solid var(--border-light);
}

.poster-page__comment-label {
  font-size: var(--fs-26);
  font-weight: 600;
  color: var(--text-primary, #333);
  display: block;
  margin-bottom: 12rpx;
}

.poster-page__comment-text {
  font-size: var(--fs-28);
  color: var(--text-secondary, #666);
  line-height: 1.6;
  font-style: italic;
}

.poster-page__footer {
  background: var(--bg-card, #fff);
  padding: 32rpx;
  display: flex;
  align-items: center;
  gap: 20rpx;
  border-top: 1rpx solid var(--border-light);
}

.poster-page__qrcode-box {
  width: 140rpx;
  height: 140rpx;
}

.poster-page__qrcode-img {
  width: 140rpx;
  height: 140rpx;
}

.poster-page__qrcode-placeholder {
  width: 140rpx;
  height: 140rpx;
  background: var(--bg-primary);
  border-radius: var(--radius-sm, 8rpx);
  display: flex;
  align-items: center;
  justify-content: center;
}

.poster-page__qrcode-loading {
  font-size: var(--fs-20);
  color: var(--text-tertiary, #999);
}

.poster-page__footer-text {
  flex: 1;
}

.poster-page__app-name {
  font-size: var(--fs-32);
  font-weight: 700;
  color: var(--text-primary, #333);
  display: block;
}

.poster-page__slogan {
  font-size: var(--fs-24);
  color: var(--text-tertiary, #999);
}

/* T7.3: 隐藏的导出画布 */
.poster-page__export-canvas {
  position: fixed;
  left: -9999px;
  top: 0;
  pointer-events: none;
}

.poster-page__actions {
  position: fixed;
  bottom: 0;
  left: 0;
  right: 0;
  padding: 24rpx;
  background: var(--bg-card, #fff);
  box-shadow: 0 -4rpx 16rpx rgba(0, 0, 0, 0.06);
}

.poster-page__save-btn {
  width: 100%;
  height: 88rpx;
  background: var(--accent, var(--accent));
  color: #fff;
  border-radius: 44rpx;
  font-size: var(--fs-32);
  border: none;
}
</style>
