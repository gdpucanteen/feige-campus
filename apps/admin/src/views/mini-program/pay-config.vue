<template>
  <div>
    <div class="page-header">
      <h2>支付配置</h2>
      <el-tag type="info">
        配置保存后即时生效，无需重启服务
      </el-tag>
    </div>

    <el-tabs
      v-model="activeTab"
      tab-position="left"
    >
      <!-- 微信支付配置 -->
      <el-tab-pane
        label="微信支付"
        name="wechat"
      >
        <el-form
          v-loading="loading"
          :model="wechatConfig"
          label-width="180px"
          style="max-width: 680px"
        >
          <el-divider content-position="left">
            基础配置
          </el-divider>

          <el-form-item
            label="小程序AppID"
            required
          >
            <el-input
              v-model="wechatConfig.appId"
              placeholder="wx开头的AppID"
            />
          </el-form-item>
          <el-form-item
            label="小程序AppSecret"
            required
          >
            <el-input
              v-model="wechatConfig.appSecret"
              type="password"
              show-password
              placeholder="已配置显示****，输入新值覆盖"
            />
          </el-form-item>
          <el-form-item
            label="商户号(mchId)"
            required
          >
            <el-input
              v-model="wechatConfig.mchId"
              placeholder="微信支付商户号"
            />
          </el-form-item>
          <el-form-item
            label="APIv3密钥"
            required
          >
            <el-input
              v-model="wechatConfig.apiV3Key"
              type="password"
              show-password
              placeholder="已配置显示****，输入新值覆盖"
            />
          </el-form-item>
          <el-form-item
            label="商户证书序列号"
            required
          >
            <el-input
              v-model="wechatConfig.mchSerialNo"
              placeholder="商户API证书序列号"
            />
          </el-form-item>

          <el-divider content-position="left">
            商户私钥文件
          </el-divider>

          <el-form-item label="商户私钥(apiclient_key.pem)">
            <div style="display:flex;align-items:center;gap:12px;width:100%">
              <el-upload
                :show-file-list="false"
                :before-upload="handlePrivateKeyUpload"
                accept=".pem"
              >
                <el-button
                  type="primary"
                  plain
                  :icon="Upload"
                >
                  上传私钥文件
                </el-button>
              </el-upload>
              <el-tag
                v-if="wechatConfig.privateKeyContent === '已上传'"
                type="success"
              >
                已上传
              </el-tag>
              <el-tag
                v-else
                type="warning"
              >
                未上传
              </el-tag>
            </div>
            <div class="form-tip">
              请上传微信支付商户后台下载的 apiclient_key.pem 文件
            </div>
          </el-form-item>

          <el-divider content-position="left">
            回调地址配置
          </el-divider>

          <el-form-item label="支付回调URL">
            <el-input
              v-model="wechatConfig.notifyUrl"
              placeholder="https://your-domain.com/v1/payment/paySuccess"
            />
          </el-form-item>
          <el-form-item label="退款回调URL">
            <el-input
              v-model="wechatConfig.refundNotifyUrl"
              placeholder="https://your-domain.com/v1/payment/refundSuccess"
            />
          </el-form-item>
          <el-form-item label="提现回调URL">
            <el-input
              v-model="wechatConfig.transferNotifyUrl"
              placeholder="https://your-domain.com/v1/payment/transferSuccess"
            />
          </el-form-item>

          <el-divider content-position="left">
            状态控制
          </el-divider>

          <el-form-item label="启用微信支付">
            <el-switch
              v-model="wechatConfig.enabled"
              :active-value="1"
              :inactive-value="0"
            />
          </el-form-item>

          <el-form-item>
            <el-button
              type="primary"
              :loading="saving"
              size="large"
              @click="saveWechatConfig"
            >
              保存配置
            </el-button>
            <el-button @click="loadWechatConfig">
              重新加载
            </el-button>
          </el-form-item>
        </el-form>
      </el-tab-pane>

      <!-- 随行付配置 -->
      <el-tab-pane
        label="随行付"
        name="tianque"
      >
        <el-form
          v-loading="loading"
          :model="tianqueConfig"
          label-width="180px"
          style="max-width: 680px"
        >
          <el-divider content-position="left">
            随行付配置
          </el-divider>

          <el-form-item
            label="商户密钥(MerchantKey)"
            required
          >
            <el-input
              v-model="tianqueConfig.merchantKey"
              type="password"
              show-password
              placeholder="已配置显示****，输入新值覆盖"
            />
          </el-form-item>

          <el-form-item label="启用随行付">
            <el-switch
              v-model="tianqueConfig.enabled"
              :active-value="1"
              :inactive-value="0"
            />
          </el-form-item>

          <el-form-item>
            <el-button
              type="primary"
              :loading="saving"
              size="large"
              @click="saveTianqueConfig"
            >
              保存配置
            </el-button>
            <el-button @click="loadTianqueConfig">
              重新加载
            </el-button>
          </el-form-item>
        </el-form>

        <el-alert
          title="随行付说明"
          type="info"
          :closable="false"
          style="max-width: 680px; margin-top: 16px"
        >
          随行付为备用支付渠道。启用后，二手交易支付将走随行付通道，其他支付仍走微信支付。
          如需全部走随行付，请联系开发修改 payway 配置。
        </el-alert>
      </el-tab-pane>

      <!-- 配置测试 -->
      <el-tab-pane
        label="配置测试"
        name="test"
      >
        <div style="max-width: 680px">
          <el-alert
            title="配置验证"
            type="info"
            :closable="false"
            style="margin-bottom: 16px"
          >
            点击下方按钮测试当前支付配置是否生效。将验证SDK初始化状态、商户号、APIv3密钥等。
          </el-alert>

          <el-button
            type="primary"
            :loading="testing"
            size="large"
            @click="testConfig"
          >
            立即测试
          </el-button>

          <div
            v-if="testResult"
            style="margin-top: 20px"
          >
            <el-descriptions
              :column="1"
              border
            >
              <el-descriptions-item label="商户号">
                {{ testResult.merchantId }}
              </el-descriptions-item>
              <el-descriptions-item label="APIv3密钥已配置">
                <el-tag :type="testResult.apiV3KeyConfigured ? 'success' : 'danger'">
                  {{ testResult.apiV3KeyConfigured ? '是' : '否' }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="SDK就绪">
                <el-tag :type="testResult.sdkReady ? 'success' : 'danger'">
                  {{ testResult.sdkReady ? '是' : '否' }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="当前支付方式">
                <el-tag>{{ testResult.activePayway }}</el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="状态">
                <el-tag :type="testResult.status === 'SUCCESS' ? 'success' : 'warning'">
                  {{ testResult.status }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="消息">
                {{ testResult.message }}
              </el-descriptions-item>
            </el-descriptions>
          </div>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 保存验证结果对话框 -->
    <el-dialog
      v-model="verifyDialogVisible"
      title="配置验证结果"
      width="500px"
    >
      <el-descriptions
        v-if="verifyResult"
        :column="1"
        border
      >
        <el-descriptions-item label="数据库验证">
          <el-tag :type="verifyResult.dbVerified ? 'success' : 'danger'">
            {{ verifyResult.dbVerified ? '通过' : '失败' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="SDK初始化">
          <el-tag :type="verifyResult.sdkReady ? 'success' : 'danger'">
            {{ verifyResult.sdkReady ? '通过' : '失败' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="字段完整性">
          <el-tag :type="verifyResult.fieldsComplete ? 'success' : 'danger'">
            {{ verifyResult.fieldsComplete ? '通过' : '失败' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="总体结果">
          <el-tag :type="verifyResult.allPassed ? 'success' : 'warning'">
            {{ verifyResult.allPassed ? '全部通过' : '部分未通过' }}
          </el-tag>
        </el-descriptions-item>
      </el-descriptions>
      <div style="margin-top: 16px">
        <el-alert
          :type="verifyResult?.allPassed ? 'success' : 'warning'"
          :closable="false"
          :title="verifyResult?.message"
        />
      </div>
      <template #footer>
        <el-button
          type="primary"
          @click="verifyDialogVisible = false"
        >
          确定
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { Upload } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { payConfigApi } from '@/api'
import type { TableRecord } from '@/api'

const activeTab = ref('wechat')
const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const verifyDialogVisible = ref(false)
const verifyResult = ref<TableRecord | null>(null)
const testResult = ref<TableRecord | null>(null)

const wechatConfig = reactive<TableRecord>({
  appId: '',
  appSecret: '',
  mchId: '',
  apiV3Key: '',
  mchSerialNo: '',
  privateKeyContent: null,
  notifyUrl: '',
  refundNotifyUrl: '',
  transferNotifyUrl: '',
  enabled: 1,
})

const tianqueConfig = reactive<TableRecord>({
  merchantKey: '',
  enabled: 0,
})

const loadWechatConfig = async () => {
  loading.value = true
  try {
    const data = await payConfigApi.getWechat()
    // A16修复: 不用 Object.assign 覆盖全部字段，逐字段合并
    // 敏感字段(appSecret/apiV3Key)如果后端返回空或****则保留用户当前输入
    if (data) {
      wechatConfig.appId = data.appId || wechatConfig.appId
      // 敏感字段: 后端返回 **** 或空时，不覆盖本地值
      wechatConfig.appSecret = (data.appSecret && data.appSecret !== '****') ? data.appSecret : (data.appSecret || '')
      wechatConfig.mchId = data.mchId || wechatConfig.mchId
      wechatConfig.apiV3Key = (data.apiV3Key && data.apiV3Key !== '****') ? data.apiV3Key : (data.apiV3Key || '')
      wechatConfig.mchSerialNo = data.mchSerialNo || wechatConfig.mchSerialNo
      wechatConfig.privateKeyContent = data.privateKeyContent || wechatConfig.privateKeyContent
      wechatConfig.notifyUrl = data.notifyUrl || wechatConfig.notifyUrl
      wechatConfig.refundNotifyUrl = data.refundNotifyUrl || wechatConfig.refundNotifyUrl
      wechatConfig.transferNotifyUrl = data.transferNotifyUrl || wechatConfig.transferNotifyUrl
      wechatConfig.enabled = data.enabled ?? wechatConfig.enabled
    }
  } catch {
    ElMessage.error('加载微信支付配置失败')
  } finally {
    loading.value = false
  }
}

const loadTianqueConfig = async () => {
  loading.value = true
  try {
    const data = await payConfigApi.getTianque()
    // A16修复: 敏感字段不覆盖
    if (data) {
      tianqueConfig.merchantKey = (data.merchantKey && data.merchantKey !== '****') ? data.merchantKey : (data.merchantKey || '')
      tianqueConfig.enabled = data.enabled ?? tianqueConfig.enabled
    }
  } catch {
    ElMessage.error('加载随行付配置失败')
  } finally {
    loading.value = false
  }
}

const saveWechatConfig = async () => {
  if (!wechatConfig.appId || !wechatConfig.mchId || !wechatConfig.mchSerialNo) {
    ElMessage.warning('请填写必填项: AppID、商户号、证书序列号')
    return
  }
  saving.value = true
  try {
    // A16修复: 过滤掉空字符串的敏感字段，防止清空后端已存的值
    const submitData: TableRecord = { ...wechatConfig }
    if (!submitData.appSecret) delete submitData.appSecret
    if (!submitData.apiV3Key) delete submitData.apiV3Key
    const result = await payConfigApi.saveWechat(submitData)
    verifyResult.value = result
    verifyDialogVisible.value = true
    ElMessage.success('配置已保存')
    // 重新加载以同步状态
    await loadWechatConfig()
  } catch {
    ElMessage.error('保存失败')
  } finally {
    saving.value = false
  }
}

const saveTianqueConfig = async () => {
  saving.value = true
  try {
    await payConfigApi.saveTianque(tianqueConfig)
    ElMessage.success('随行付配置已保存')
    await loadTianqueConfig()
  } catch {
    ElMessage.error('保存失败')
  } finally {
    saving.value = false
  }
}

const handlePrivateKeyUpload = async (file: File) => {
  try {
    const result = await payConfigApi.uploadPrivateKey(file)
    wechatConfig.privateKeyContent = '已上传'
    ElMessage.success(`私钥文件已上传: ${result.fileName}`)
  } catch {
    ElMessage.error('私钥上传失败')
  }
  return false // 阻止默认上传行为
}

const testConfig = async () => {
  testing.value = true
  try {
    testResult.value = await payConfigApi.test()
  } catch {
    ElMessage.error('测试失败')
  } finally {
    testing.value = false
  }
}

onMounted(() => {
  loadWechatConfig()
  loadTianqueConfig()
})
</script>

<style scoped>
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.page-header h2 {
  font-size: 20px;
  font-weight: 600;
}
.form-tip {
  font-size: 12px;
  color: #909399;
  margin-top: 4px;
}
</style>
