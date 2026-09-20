<template>
  <view class="rider-apply-page">
    <CustomNavBar :title="t('成为骑手')" show-back />
    <view v-if="loading" class="ra-loading"><text>{{ t('加载中...') }}</text></view>

    <!-- 已有申请: 状态展示 -->
    <view v-else-if="riderInfo" class="ra-card">
      <!-- P0-1: 审核状态 0=审核中 1=已通过 2=已驳回（对齐后端 auditRider 语义） -->
      <view v-if="riderInfo.auditState === 0" class="ra-status ra-status--pending">
        <view class="medal medal--sm medal--warning"><view class="fi fi--lg fi-clock" /></view>
        <text class="ra-status__title">{{ t('审核中') }}</text>
        <text class="ra-status__desc">{{ t('您的骑手申请已提交，平台将在1-3个工作日内完成审核') }}</text>
      </view>
      <view v-else-if="riderInfo.auditState === 1" class="ra-status ra-status--approved">
        <view class="medal medal--sm medal--success"><view class="fi fi--lg fi-check" /></view>
        <text class="ra-status__title">{{ t('认证骑手') }}</text>
        <text class="ra-status__desc">{{ t('您已通过骑手认证，可在跑腿大厅接单赚钱') }}</text>
        <view class="ra-metrics">
          <view class="ra-metrics__item">
            <text class="ra-metrics__num">{{ riderInfo.rating ?? '5.0' }}</text>
            <text class="ra-metrics__label">{{ t('评分') }}</text>
          </view>
          <view class="ra-metrics__item">
            <text class="ra-metrics__num">{{ riderInfo.totalOrders ?? 0 }}</text>
            <text class="ra-metrics__label">{{ t('接单量') }}</text>
          </view>
          <view class="ra-metrics__item">
            <text class="ra-metrics__num">{{ riderInfo.totalIncome ?? '0.00' }}</text>
            <text class="ra-metrics__label">{{ t('累计收益(元)') }}</text>
          </view>
        </view>
        <button class="ra-btn" @tap="goErrandHall">{{ t('去接单') }}</button>
      </view>
      <view v-else class="ra-status ra-status--rejected">
        <view class="medal medal--sm medal--danger"><view class="fi fi--lg fi-close" /></view>
        <text class="ra-status__title">{{ t('审核未通过') }}</text>
        <text class="ra-status__desc">{{ t('很遗憾，您的骑手申请未通过审核。如有疑问请联系平台客服') }}</text>
      </view>
    </view>

    <!-- 无申请记录: 申请表单（字段对齐后端 ErrandRiderController.RiderApplyDTO: realName 必填，其余选填） -->
    <view v-else class="ra-card">
      <view class="ra-form-head">
        <view class="medal medal--sm medal--accent"><view class="fi fi--lg fi-bolt" /></view>
        <text class="ra-status__title">{{ t('申请成为骑手') }}</text>
        <text class="ra-status__desc">{{ t('认证通过后即可在跑腿大厅接单，收益即时入账钱包') }}</text>
      </view>
      <view class="ra-field">
        <text class="ra-field__label">{{ t('真实姓名') }}<text class="ra-field__req">*</text></text>
        <input v-model="form.realName" class="ra-field__input" :placeholder="t('请输入真实姓名')" :maxlength="30" />
      </view>
      <view class="ra-field">
        <text class="ra-field__label">{{ t('学号') }}</text>
        <input v-model="form.studentId" class="ra-field__input" :placeholder="t('请输入学号（选填）')" :maxlength="30" />
      </view>
      <view class="ra-field">
        <text class="ra-field__label">{{ t('身份证号') }}</text>
        <input v-model="form.idCard" class="ra-field__input" :placeholder="t('用于实名核验（选填）')" :maxlength="18" />
      </view>
      <view class="ra-field">
        <text class="ra-field__label">{{ t('资质证明') }}</text>
        <view class="ra-upload">
          <image
            v-if="form.qualificationImg"
            :src="form.qualificationImg"
            mode="aspectFill"
            class="ra-upload__img"
            @tap="previewQualification"
          />
          <view v-else class="ra-upload__add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseQualification">
            <text class="ra-upload__icon">+</text>
            <text class="ra-upload__text">{{ t('上传照片') }}</text>
          </view>
        </view>
        <text class="ra-field__tip">{{ t('可上传学生证/校园卡等资质照片，加快审核') }}</text>
      </view>
      <button class="ra-btn" :disabled="submitting" @tap="handleSubmit">
        {{ submitting ? t('提交中...') : t('提交申请') }}
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { request, ossApi } from '@/services/api'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()

// 对齐后端 ErrandRider 实体可序列化字段（idCard/studentId/qualificationImg/balance 均为 @JsonIgnore 不回传）
interface RiderInfo {
  id?: string
  realName?: string
  auditState?: number
  rating?: number
  totalOrders?: number
  totalIncome?: number | string
}

const loading = ref(true)
const submitting = ref(false)
const riderInfo = ref<RiderInfo | null>(null)
const form = reactive({
  realName: '',
  studentId: '',
  idCard: '',
  qualificationImg: '',
})

useLoad(() => {
  loadRiderInfo()
})

const loadRiderInfo = async () => {
  loading.value = true
  try {
    // 未申请时后端返回 data=null → 视为可提交表单
    const res = await request<RiderInfo | null>({ url: '/v1/rider/info' })
    riderInfo.value = res || null
  } catch {
    // 查询失败按未申请处理，允许展示表单（提交时后端会兜底校验重复申请）
    riderInfo.value = null
  } finally {
    loading.value = false
  }
}

const chooseQualification = () => {
  Taro.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: async (res) => {
      try {
        Taro.showLoading({ title: t('上传中...') })
        const url = await ossApi.uploadImage(res.tempFilePaths[0], 'rider')
        form.qualificationImg = url
      } catch {
        Taro.showToast({ title: t('上传失败'), icon: 'none' })
      } finally {
        Taro.hideLoading()
      }
    },
  })
}

const previewQualification = () => {
  if (!form.qualificationImg) return
  Taro.previewImage({ urls: [form.qualificationImg] })
}

const handleSubmit = async () => {
  if (submitting.value) return
  if (!form.realName.trim()) {
    Taro.showToast({ title: t('请输入真实姓名'), icon: 'none' })
    return
  }
  if (form.idCard && !/^\d{17}[\dXx]$/.test(form.idCard.trim())) {
    Taro.showToast({ title: t('身份证号格式不正确'), icon: 'none' })
    return
  }
  submitting.value = true
  try {
    await request<RiderInfo>({
      url: '/v1/rider/apply',
      method: 'POST',
      data: {
        realName: form.realName.trim(),
        studentId: form.studentId.trim() || undefined,
        idCard: form.idCard.trim() || undefined,
        qualificationImg: form.qualificationImg || undefined,
      },
    })
    Taro.showToast({ title: t('申请已提交'), icon: 'success' })
    loadRiderInfo()
  } catch (e) {
    Taro.showToast({ title: e instanceof Error && e.message ? e.message : t('提交失败'), icon: 'none' })
  } finally {
    submitting.value = false
  }
}

const goErrandHall = () => {
  Taro.navigateTo({ url: '/package_errand/pages/errand-list/index' })
}
</script>

<style lang="scss">
.rider-apply-page {
  min-height: 100vh;
  background: var(--bg-primary);
  padding-bottom: calc(40rpx + env(safe-area-inset-bottom));
}
.ra-loading {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 60vh;
  color: var(--text-tertiary);
  font-size: var(--fs-28);
}
.ra-card {
  background: var(--bg-card);
  margin: 16rpx;
  border-radius: 20rpx;
  padding: 40rpx 32rpx;
}
.ra-status,
.ra-form-head {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16rpx;
  padding: 24rpx 0;
}
/* 状态徽标用共享 .medal 柔光盘（app.scss），不再本地重复一套尺寸 */
.ra-status__title {
  font-size: var(--fs-36);
  font-weight: 700;
  color: var(--text-primary);
}
.ra-status__desc {
  font-size: var(--fs-26);
  color: var(--text-tertiary);
  text-align: center;
  line-height: 1.6;
}
.ra-metrics {
  display: flex;
  width: 100%;
  margin-top: 16rpx;
  &__item {
    flex: 1;
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8rpx;
  }
  &__num {
    font-size: var(--fs-36);
    font-weight: 700;
    color: var(--accent);
  }
  &__label {
    font-size: var(--fs-22);
    color: var(--text-tertiary);
  }
}
.ra-field {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
  margin-top: 28rpx;
  &__label {
    font-size: var(--fs-26);
    color: var(--text-primary);
    font-weight: 600;
  }
  &__req {
    color: var(--danger);
    margin-left: 4rpx;
  }
  &__input {
    height: 84rpx;
    background: var(--bg-fill);
    border-radius: 12rpx;
    padding: 0 24rpx;
    font-size: var(--fs-28);
  }
  &__tip {
    font-size: var(--fs-22);
    color: var(--text-tertiary);
  }
}
.ra-upload {
  &__add {
    width: 200rpx;
    height: 200rpx;
    border: 2rpx dashed var(--accent);
    border-radius: 12rpx;
    background: var(--info-bg);
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 4rpx;
  }
  &__icon {
    font-size: var(--fs-56);
    color: var(--accent);
  }
  &__text {
    font-size: var(--fs-22);
    color: var(--text-secondary);
  }
  &__img {
    width: 200rpx;
    height: 200rpx;
    border-radius: 12rpx;
  }
}
.ra-btn {
  margin-top: 40rpx;
  width: 100%;
  height: 88rpx;
  background: var(--accent);
  color: #fff;
  border-radius: 44rpx;
  font-size: var(--fs-32);
  border: none;
  line-height: 88rpx;

  &[disabled] {
    background: rgba(79, 70, 229, 0.5);
    color: rgba(255, 255, 255, 0.8);
  }
}

/* 暗色不再单列覆盖块：基样式已令牌化，由 app.scss 的 :root/.theme-dark 双通道切换。 */
</style>
