<template>
  <view class="publish-party">
    <CustomNavBar :title="t('发布组局')" show-back />
    <scroll-view scroll-y class="form-scroll">
      <!-- 组局分类 -->
      <view class="card">
        <view class="card__head">
          <text class="card__title">{{ t('选择主题') }}</text>
          <view class="card__count">
            <text class="card__count-label">{{ t('已攒') }}</text>
            <text class="card__count-num">{{ totalPeople }}</text>
            <text class="card__count-label">{{ t('人') }}</text>
          </view>
        </view>
        <view class="topic-list">
          <view
            v-for="item in kindList"
            :key="item.kindId"
            class="topic t-press"
            :class="{ 'topic--active': form.kindId === item.kindId }"
            hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="selectKind(item)">
            <text>{{ item.kindName }}</text>
          </view>
        </view>
      </view>

      <!-- 活动详情 -->
      <text class="section-title">{{ t('活动详情') }}</text>
      <view class="card card--detail">
        <textarea
          v-model="form.detail"
          class="textarea"
          :placeholder="t('请输入详情,如时间地点和内容')"
          placeholder-style="color:#AAAAAA"
          :maxlength="2000"
        />
        <!-- 图片上传 -->
        <view class="upload-area">
          <view v-for="(img, idx) in imageList" :key="idx" class="upload-item">
            <image :src="img" mode="aspectFill" class="upload-img" @tap="previewImage(idx)" />
            <text class="upload-del t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="removeImage(idx)">✕</text>
          </view>
          <view v-if="imageList.length < 9" class="upload-add t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="chooseImage">
            <text class="upload-add-icon">+</text>
            <text class="upload-add-text">{{ t('添加图片') }}</text>
          </view>
        </view>
      </view>

      <!-- 活动地点 -->
      <view class="form-row">
        <text class="form-label">{{ t('活动地点') }}</text>
        <input v-model="form.address" class="form-input" :placeholder="t('请输入活动地点')" />
      </view>

      <!-- 人数限制 -->
      <view class="form-row">
        <text class="form-label">{{ t('活动人数') }}</text>
        <view class="num-control">
          <text class="num-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="changeNum(-1)">−</text>
          <text class="num-val">{{ form.num }}</text>
          <text class="num-btn t-press" hover-class="h-pill" :hover-start-time="0" :hover-stay-time="90" @tap="changeNum(1)">+</text>
        </view>
      </view>

      <!-- 性别限制 -->
      <view class="form-row t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="showSexPicker = true">
        <text class="form-label">{{ t('性别限制') }}</text>
        <view class="picker-value">
          <text>{{ form.sexType || t('不限性别') }}</text>
          <text class="picker-arrow">›</text>
        </view>
      </view>

      <!-- 活动时间 -->
      <view class="form-row t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="showTimePicker = true">
        <text class="form-label">{{ t('活动时间') }}</text>
        <view class="picker-value">
          <text>{{ form.time ? formatTime(form.time) : t('请选择时间') }}</text>
          <text class="picker-arrow">›</text>
        </view>
      </view>

      <!-- 支付方式 -->
      <view class="form-row t-press" hover-class="h-card" :hover-start-time="0" :hover-stay-time="90" @tap="showPayPicker = true">
        <text class="form-label">{{ t('支付方式') }}</text>
        <view class="picker-value">
          <text>{{ form.payType || t('请选择方式') }}</text>
          <text class="picker-arrow">›</text>
        </view>
      </view>

      <!-- 功能A: 每人费用 — 选"在线收费"后平台真实代收，加入者先支付再占名额 -->
      <view v-if="form.payType === '在线收费'" class="form-row">
        <text class="form-label">{{ t('每人费用(元)') }}</text>
        <input v-model="form.price" class="form-input form-input--price" type="digit"
          :placeholder="t('如 20.00')" />
      </view>
      <view class="fee-hint">
        <text>{{ t('每人费用说明：选择"在线收费"并填写金额后，加入者需先在线支付该费用（平台代收、支付成功才占名额）；选择其他方式或金额为 0 表示免费/到店线下结算。') }}</text>
      </view>
    </scroll-view>

    <!-- 底部提交 -->
    <view class="footer">
      <button class="submit-btn" :loading="submitting" @tap="handleSubmit">{{ t('确定发布') }}</button>
    </view>

    <!-- 性别选择 -->
    <view v-if="showSexPicker" class="mask t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showSexPicker = false">
      <view class="sheet t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="sheet__title">{{ t('选择性别限制') }}</view>
        <view class="sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="pickSex(0, '不限性别')">{{ t('不限性别') }}</view>
        <view class="sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="pickSex(1, '限性别')">{{ t('限性别') }}</view>
        <view class="sheet__cancel t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showSexPicker = false">{{ t('取消') }}</view>
      </view>
    </view>

    <!-- 支付方式选择 — P0-5: 取消"AA制"假线上收款标签；功能A: 新增"在线收费"= 平台真实代收每人费用 -->
    <view v-if="showPayPicker" class="mask t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showPayPicker = false">
      <view class="sheet t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="sheet__title">{{ t('选择支付方式') }}</view>
        <view class="sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="pickPay('免费')">{{ t('免费') }}</view>
        <view class="sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="pickPay('我请客')">{{ t('我请客（发起人承担）') }}</view>
        <view class="sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="pickPay('到店AA')">{{ t('到店AA（线下各付各的）') }}</view>
        <view class="sheet__item t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="pickPay('在线收费')">{{ t('在线收费（平台代收，按人收取）') }}</view>
        <view class="sheet__cancel t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showPayPicker = false">{{ t('取消') }}</view>
      </view>
    </view>

    <!-- 时间选择 -->
    <view v-if="showTimePicker" class="mask t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showTimePicker = false">
      <view class="sheet t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap.stop>
        <view class="sheet__title">{{ t('选择活动时间') }}</view>
        <picker mode="date" class="full-picker" @change="onDateChange">
          <view class="picker-row">📅 日期: {{ tempDate || t('请选择') }}</view>
        </picker>
        <picker mode="time" class="full-picker" @change="onTimeChange">
          <view class="picker-row">🕐 时间: {{ tempTime || t('请选择') }}</view>
        </picker>
        <view class="sheet__item sheet__item--confirm t-press" hover-class="h-row" :hover-start-time="0" :hover-stay-time="90" @tap="confirmTime">{{ t('确认') }}</view>
        <view class="sheet__cancel t-press" hover-class="h-dim" :hover-start-time="0" :hover-stay-time="90" @tap="showTimePicker = false">{{ t('取消') }}</view>
      </view>
    </view>
  </view>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import Taro, { useLoad } from '@tarojs/taro'
import CustomNavBar from '@/components/CustomNavBar.vue'
import { partyApi, ossApi } from '@/services/api'
import { useAuthStore } from '@/stores/auth'
import { useI18n } from 'vue-i18n'

const { t } = useI18n()
interface KindItem {
  kindId: number
  kindName: string
}

interface PickerEvent {
  detail: { value: string }
}

const auth = useAuthStore()
const submitting = ref(false)
const totalPeople = ref(0)
const kindList = ref<KindItem[]>([])
const imageList = ref<string[]>([])
const showSexPicker = ref(false)
const showPayPicker = ref(false)
const showTimePicker = ref(false)
const tempDate = ref('')
const tempTime = ref('')

const form = reactive({
  title: '',
  kindId: null as number | null,
  detail: '',
  time: '' as string,
  address: '',
  sexId: 0,
  sexType: '',
  payType: '',
  price: '' as string,
  num: 1,
  manNum: 0,
  womanNum: 0,
  images: '',
})

useLoad(() => {
  loadKindList()
  loadTotalPeople()
})

const loadKindList = async () => {
  try {
    const res = await partyApi.kindList(auth.schoolId)
    kindList.value = res as KindItem[] || []
  } catch { Taro.showToast({ title: t('分类加载失败'), icon: 'none' }) }
}

const loadTotalPeople = async () => {
  try {
    totalPeople.value = (await partyApi.totalPeople(auth.schoolId) as number) || 0
  } catch (e) { console.warn('发布失败', e) }
}

const selectKind = (item: KindItem) => {
  form.kindId = item.kindId
  form.title = item.kindName
}

const changeNum = (delta: number) => {
  const val = form.num + delta
  if (val < 1) { Taro.showToast({ title: t('最少1人'), icon: 'none' }); return }
  form.num = val
}

const pickSex = (sexId: number, sexType: string) => {
  form.sexId = sexId
  form.sexType = sexType
  showSexPicker.value = false
}

const pickPay = (payType: string) => {
  form.payType = payType
  showPayPicker.value = false
  // P0-5: 明确 AA 为线下结算 — 平台不代收款，避免"显示AA实际无人收款"的预期落差
  if (payType === '到店AA') {
    Taro.showModal({
      title: t('到店AA说明'),
      content: t('到店AA为线下自行结算，平台不代收费用。费用规则请在活动详情中说明清楚'),
      showCancel: false,
    })
  }
  // 功能A: 在线收费 = 平台真实代收每人费用，加入者先支付再占名额
  if (payType === '在线收费') {
    Taro.showModal({
      title: t('在线收费说明'),
      content: t('请填写每人费用，加入者需先在线支付（平台代收），支付成功后正式加入并占用名额'),
      showCancel: false,
    })
  }
}

const onDateChange = (e: PickerEvent) => { tempDate.value = e.detail.value }
const onTimeChange = (e: PickerEvent) => { tempTime.value = e.detail.value }
const confirmTime = () => {
  if (!tempDate.value || !tempTime.value) {
    Taro.showToast({ title: t('请选择日期和时间'), icon: 'none' }); return
  }
  // BUG-6修复: 后端 PartyCreateDTO.time 为 LocalDateTime，Jackson 默认按 ISO 解析，
  // 空格分隔（"2026-09-08 20:00"）会 DateTimeParseException → 发布必然失败。
  // 改为 ISO 格式 "yyyy-MM-ddTHH:mm:ss"
  form.time = `${tempDate.value}T${tempTime.value}:00`
  showTimePicker.value = false
}

// BUG-6修复(附带): form.time 现为 ISO 格式，回显时转 "yyyy-MM-dd HH:mm"（参数名有意避开外层 i18n 的 t）
const formatTime = (time: string) => time.replace('T', ' ').substring(0, 16)

const chooseImage = () => {
  Taro.chooseImage({
    count: 9 - imageList.value.length,
    sizeType: ['compressed'],
    success: async (res) => {
      for (const path of res.tempFilePaths) {
        try {
          Taro.showLoading({ title: t('上传中...') })
          const url = await ossApi.uploadImage(path, 'party')
          imageList.value.push(url)
        } catch { Taro.showToast({ title: t('上传失败'), icon: 'none' }) }
        finally { Taro.hideLoading() }
      }
    }
  })
}

const removeImage = (idx: number) => { imageList.value.splice(idx, 1) }

const previewImage = (idx: number) => {
  Taro.previewImage({ urls: imageList.value, current: imageList.value[idx] })
}

const handleSubmit = async () => {
  // BUG-7修复: 防重复提交守卫，请求在途时忽略再次点击
  if (submitting.value) return
  if (!form.kindId) { Taro.showToast({ title: t('请选择主题'), icon: 'none' }); return }
  if (!form.time) { Taro.showToast({ title: t('请选择活动时间'), icon: 'none' }); return }
  if (!form.detail) { Taro.showToast({ title: t('请输入活动详情'), icon: 'none' }); return }
  if (!form.payType) { Taro.showToast({ title: t('请选择支付方式'), icon: 'none' }); return }
  // 功能A: 在线收费必须填写每人费用（>0），其余方式强制 price=0（平台不代收）
  const priceNum = parseFloat(form.price)
  const perPersonFee = Number.isFinite(priceNum) && priceNum > 0 ? priceNum : 0
  if (form.payType === '在线收费' && perPersonFee <= 0) {
    Taro.showToast({ title: t('请填写大于0的每人费用'), icon: 'none' })
    return
  }

  submitting.value = true
  try {
    await partyApi.create({
      title: form.title,
      kindId: form.kindId,
      detail: form.detail,
      time: form.time,
      address: form.address,
      sexId: form.sexId,
      sexType: form.sexType,
      payType: form.payType,
      // 功能A: price 语义 = 每人费用；>0 时后端要求加入者先支付（平台代收）
      price: perPersonFee > 0 ? perPersonFee : 0,
      num: form.num,
      manNum: form.manNum,
      womanNum: form.womanNum,
      images: imageList.value.join(','),
    })
    Taro.showToast({ title: t('发布成功'), icon: 'success' })
    setTimeout(() => Taro.navigateBack(), 1000)
  } catch { Taro.showToast({ title: t('发布失败'), icon: 'none' }) }
  finally { submitting.value = false }
}
</script>

<style lang="scss">
.publish-party { min-height: 100vh; background: var(--bg-primary); }
.form-scroll { height: calc(100vh - 200rpx); padding-bottom: 160rpx; }

.card {
  margin: 16rpx; padding: 28rpx; border-radius: 20rpx; background: var(--bg-card);
  box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04);
  &__head { display: flex; justify-content: space-between; align-items: center; }
  &__title { font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); }
  &__count {
    display: flex; align-items: baseline; padding: 6rpx 16rpx;
    border-radius: 999rpx; background: var(--info-bg);
  }
  &__count-label { font-size: var(--fs-22); color: var(--text-secondary); }
  &__count-num { margin: 0 4rpx; font-size: var(--fs-30); font-weight: 800; color: var(--accent); }
  &--detail { padding: 0; overflow: hidden; }
}

.section-title { display: block; margin: 24rpx 20rpx 14rpx; font-size: var(--fs-30); font-weight: 700; color: var(--text-primary); }

.topic-list { display: flex; flex-wrap: wrap; gap: 14rpx; margin-top: 18rpx; }
.topic {
  height: 60rpx; padding: 0 18rpx; border-radius: 999rpx;
  background: var(--bg-primary); color: var(--text-secondary);
  display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-24); font-weight: 600;
}
.topic--active { background: var(--accent-bg); border-color: var(--accent-bg); color: var(--accent); }

.textarea {
  width: 100%; min-height: 190rpx; padding: 28rpx;
  font-size: var(--fs-28); line-height: 42rpx; color: var(--text-primary); box-sizing: border-box;
}

.upload-area { display: flex; flex-wrap: wrap; gap: 12rpx; padding: 4rpx 28rpx 28rpx; }
.upload-item { position: relative; width: 132rpx; height: 132rpx; }
.upload-img { width: 100%; height: 100%; border-radius: 12rpx; }
.upload-del {
  position: absolute; top: -8rpx; right: -8rpx; width: 36rpx; height: 36rpx;
  background: rgba(0,0,0,0.5); color: #fff; border-radius: 50%;
  display: flex; align-items: center; justify-content: center; font-size: var(--fs-20);
}
.upload-add {
  width: 132rpx; height: 132rpx; border: 2rpx dashed var(--accent); border-radius: 12rpx;
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  background: var(--info-bg);
}
.upload-add-icon { font-size: var(--fs-48); color: var(--accent); }
.upload-add-text { font-size: var(--fs-20); color: var(--text-secondary); margin-top: 4rpx; }

.form-row {
  display: flex; align-items: center; justify-content: space-between;
  margin: 0 16rpx 16rpx; padding: 24rpx 28rpx; border-radius: 20rpx;
  background: var(--bg-card); box-shadow: 0 4rpx 16rpx rgba(0,0,0,0.04);
}
.form-label { font-size: var(--fs-28); font-weight: 700; color: var(--text-primary); }
.form-input { flex: 1; text-align: right; font-size: var(--fs-28); color: var(--text-secondary); }
.form-input--price { color: var(--danger); font-weight: 600; }

/* 功能A: 每人费用说明文案 */
.fee-hint { margin: -6rpx 32rpx 16rpx; }
.fee-hint text { font-size: var(--fs-22); color: var(--text-tertiary); line-height: 1.6; }

.picker-value { display: flex; align-items: center; gap: 8rpx; color: var(--text-secondary); font-size: var(--fs-28); }
.picker-arrow { font-size: var(--fs-36); color: var(--text-disabled); }

.num-control { display: flex; align-items: center; gap: 24rpx; }
.num-btn {
  width: 56rpx; height: 56rpx; border-radius: 50%; background: var(--info-bg);
  display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-36); color: var(--accent); font-weight: 700;
}
.num-val { font-size: var(--fs-32); font-weight: 600; min-width: 40rpx; text-align: center; }

.footer {
  position: fixed; left: 0; right: 0; bottom: 0;
  background: var(--bg-card); padding: 16rpx 28rpx calc(16rpx + env(safe-area-inset-bottom));
  box-shadow: 0 -4rpx 18rpx rgba(0,0,0,0.05); z-index: 100;
}
.submit-btn {
  width: 100%; height: 88rpx; background: var(--accent); color: #fff;
  border-radius: 44rpx; font-size: var(--fs-32); font-weight: 700; border: none;
}

.mask {
  position: fixed; top: 0; left: 0; right: 0; bottom: 0;
  background: rgba(0,0,0,0.4); z-index: 2000;
  display: flex; align-items: flex-end;
}
.sheet {
  width: 100%; background: var(--bg-card); border-radius: 24rpx 24rpx 0 0;
  padding: 16rpx 0 calc(16rpx + env(safe-area-inset-bottom));
  &__title { text-align: center; font-size: var(--fs-28); color: var(--text-tertiary); padding: 20rpx 0; }
  &__item { text-align: center; font-size: var(--fs-32); color: var(--text-primary); padding: 28rpx 0; border-top: 1rpx solid var(--border-light);
    &--confirm { color: var(--accent); font-weight: 600; }
  }
  &__cancel { text-align: center; font-size: var(--fs-32); color: var(--text-tertiary); padding: 28rpx 0; border-top: 1rpx solid var(--border-light); }
}
.full-picker { width: 100%; }
.picker-row { text-align: center; font-size: var(--fs-30); padding: 24rpx; border-top: 1rpx solid var(--border-light); }
</style>
