<template>
  <div class="v2-orders">
    <el-card>
      <template #header>
        <div class="v2-orders__bar">
          <span class="v2-orders__title">{{ t('admin.v2.orders.title') }}</span>
          <el-select v-model="bizTypeFilter" class="v2-orders__select" :placeholder="t('admin.v2.orders.allBiz')">
            <el-option :label="t('admin.v2.orders.allBiz')" value="" />
            <el-option v-for="value in ORDER_BIZ_TYPE_DOMAIN" :key="value" :value="value"
                       :label="bizTypeText(value)" />
          </el-select>
          <el-select v-model="stateFilter" class="v2-orders__state" filterable :placeholder="t('admin.v2.common.allStates')">
            <el-option :label="t('admin.v2.common.allStates')" value="" />
            <el-option v-for="value in ORDER_STATE_DOMAIN" :key="value" :value="value"
                       :label="`${orderStateText(value)}（${value}）`" />
          </el-select>
          <el-button :disabled="list.busy.value" @click="list.reload()">{{ t('admin.v2.common.refresh') }}</el-button>
          <el-button :disabled="list.busy.value || list.rows.value.length === 0" @click="onExportCsv">{{ t('admin.v2.orders.exportCsv') }}</el-button>
          <el-button type="primary" :loading="excel.busy.value" @click="excel.start('ORDERS')">{{ t('admin.v2.orders.exportExcelFull') }}</el-button>
          <el-button plain @click="openExportDrawer">{{ t('admin.v2.orders.exportRecords') }}</el-button>
        </div>
      </template>

      <p v-if="list.localNote.value" class="v2-orders__note">{{ list.localNote.value }}</p>
      <p class="v2-orders__note">
        {{ t('admin.v2.orders.forceNote') }}
      </p>

      <div v-if="list.phase.value === 'loading' && list.loaded.value.length === 0" class="v2-orders__phase">{{ t('admin.v2.common.loading') }}</div>
      <div v-else-if="list.phase.value === 'error' && list.loaded.value.length === 0" class="v2-orders__phase v2-orders__phase--error">
        <p>{{ list.errorText.value }}</p>
        <el-button @click="list.reload()">{{ t('admin.v2.common.retry') }}</el-button>
      </div>
      <el-empty v-else-if="list.phase.value === 'empty'" :description="t('admin.v2.orders.empty')" />

      <template v-else>
        <el-table v-loading="list.phase.value === 'loading'" :data="list.rows.value" class="v2-orders__table">
          <!-- 2026-11-13：9 列最小合计 1262 对 1082，1440 屏仍有约 180px 横滚；订单 ID 收敛为短值、
               租户不再铺 36 位 UUID、创建时间拆两行，金额/已退/参与人同步收 20px，合计落到 1082。 -->
          <el-table-column :label="t('admin.v2.orders.colOrderId')" width="168">
            <template #default="{ row }">
              <span class="v2-orders__id v2-orders__order-id" :title="asRow(row).orderId">
                <span>{{ orderIdParts(asRow(row).orderId)[0] }}</span>
                <span v-if="orderIdParts(asRow(row).orderId)[1]">{{ orderIdParts(asRow(row).orderId)[1] }}</span>
              </span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colBiz')" width="92">
            <template #default="{ row }">{{ bizTypeText(asRow(row).bizType) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="108">
            <template #default="{ row }">
              <el-tag :type="orderStateTag(asRow(row).state)">{{ orderStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colAmount')" width="100" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).amountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colRefunded')" width="100" align="right">
            <template #default="{ row }">{{ refundedText(asRow(row)) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.colPartiesShort')" width="108">
            <!-- 120px 放不下「买家 / 卖家 / 骑手」整串表头（会折成两行并把“骑手”劈开），
                 表头用「参与人」，行内仍用 买/卖/骑 三行标明角色，语义不丢。
                 双表联合行的参与人天然单边为空：缺的一方显示「—」而不是补一个假账号；
                 固定三行而不是斜杠串，行高不随内容长短参差。 -->
            <template #default="{ row }">
              <div class="v2-orders__party">
                <span><em>买</em>{{ shortId(asRow(row).buyerUserId) }}</span>
                <span><em>卖</em>{{ shortId(asRow(row).sellerUserId) }}</span>
                <span><em>骑</em>{{ shortId(asRow(row).riderUserId) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colTenant')" width="112">
            <template #default="{ row }">
              <span class="v2-orders__id" :title="asRow(row).tenantId">{{ shortId(asRow(row).tenantId) }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="104">
            <template #default="{ row }">
              <span v-if="timeParts(asRow(row).createdAt)" class="v2-orders__time">
                <span>{{ timeParts(asRow(row).createdAt)!.date }}</span>
                <span class="v2-orders__time-sub">{{ timeParts(asRow(row).createdAt)!.time }}</span>
              </span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colActions')" width="190" fixed="right">
            <template #default="{ row }">
              <!-- 10 枚按钮平铺要 700px，固定列会吃掉大半张表：金额/参与人/创建时间全被压在下面。
                   只把「详情」留在面上，其余收进「更多操作」菜单；危险动作也因此多一道点击，不易误触。 -->
              <div class="v2-orders__actions">
                <el-button
                  v-if="asRow(row).bizType === 'SECONDHAND'"
                  size="small"
                  plain
                  :disabled="list.busy.value"
                  @click="openDetail(asRow(row))"
                >{{ t('admin.v2.orders.viewDetail') }}</el-button>
                <el-dropdown trigger="click" :disabled="list.busy.value" @command="rowCommand(asRow(row))">
                  <el-button size="small" plain>{{ t('admin.v2.common.moreActions') }}</el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <!-- 沟通记录：二手买卖家的私信会话（查看即审计，理由必填）；跑腿行没有买卖家对 -->
                      <el-dropdown-item command="CONVERSATION" :disabled="asRow(row).bizType !== 'SECONDHAND'">
                        {{ t('admin.v2.orders.viewConversation') }}
                      </el-dropdown-item>
                      <!-- 风险误判申诉（V4 6.4）：一单一申诉，已有 409；理由进审计，不改写风险等级 -->
                      <el-dropdown-item command="APPEAL" :disabled="asRow(row).bizType !== 'ERRAND'" divided>
                        {{ t('admin.v2.orders.fileRiskAppeal') }}
                      </el-dropdown-item>
                      <el-dropdown-item
                        v-for="action in actions"
                        :key="action"
                        :command="action"
                        :disabled="isOrderActionBlocked(action, asRow(row).bizType)"
                        :divided="action === actions[0]"
                      >{{ ACTION_LABEL[action] }}</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </div>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="list.hasMore.value" class="v2-orders__more">
          <el-button :loading="list.loadingMore.value" @click="list.loadMore()">{{ t('admin.v2.common.loadMore') }}</el-button>
        </div>
      </template>
    </el-card>

    <el-drawer v-model="exportDrawerVisible" :title="t('admin.v2.orders.exportRecords')" size="480px">
      <el-table v-if="exportDrawerVisible" :data="excel.records.value" size="small">
        <el-table-column :label="t('admin.v2.exportDrawer.resource')" prop="resource" width="90" />
        <el-table-column :label="t('admin.v2.exportDrawer.format')" width="70">
          <template #default="{ row }">{{ row.format }}</template>
        </el-table-column>
        <el-table-column :label="t('admin.v2.exportDrawer.state')" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'SUCCEEDED' ? 'success' : row.state === 'FAILED' ? 'danger' : 'info'">
              {{ row.state }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column align="right" :label="t('admin.v2.exportDrawer.rowCount')" prop="rowCount" width="70" />
        <el-table-column :label="t('admin.v2.exportDrawer.action')" width="80">
          <template #default="{ row }">
            <el-button v-if="row.state === 'SUCCEEDED'" size="small" @click="excel.pickUp(row.jobId)">{{ t('admin.v2.orders.download') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="excel.records.value.length === 0" :description="t('admin.v2.exportDrawer.empty')" :image-size="60" />
    </el-drawer>

    <!-- 订单工作台详情（M2）：五轴 + 金额/费用快照 + 迁移时间线（trade_order_move） -->
    <el-drawer v-model="detailVisible" :title="t('admin.v2.orders.detailTitle')" size="720px">
      <p v-if="detailLoading" class="v2-orders__note">{{ t('admin.v2.common.loading') }}</p>
      <p v-else-if="detailError" class="v2-orders__phase--error">{{ detailError }}</p>
      <template v-else-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item :label="t('admin.v2.orders.colOrderId')">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="orderNo">{{ detail.orderNo }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.colBiz')">{{ detail.listingTitle || '—' }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colState')">
            {{ detail.orderState }} / {{ detail.paymentState }} / {{ detail.shippingState }} /
            {{ detail.escrowState }} / {{ detail.settlementState }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.colAmount')">
            {{ formatMoneyMinor(detail.priceMinor, detail.currency) }}
          </el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.colRefunded')">
            {{ formatMoneyMinor(detail.refundedMinor, detail.currency) }}
          </el-descriptions-item>
          <el-descriptions-item label="buyer">{{ detail.buyerId }}</el-descriptions-item>
          <el-descriptions-item label="seller">{{ detail.sellerId }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.common.colCreatedAt')">{{ formatRfc3339(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.detailVersion')">{{ detail.version }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-orders__detail-title">{{ t('admin.v2.orders.detailFee') }}</h4>
        <el-descriptions v-if="detail.fee" :column="2" border size="small">
          <el-descriptions-item :label="t('admin.v2.orders.detailItemAmount')">{{ formatMoneyMinor(detail.fee.itemAmountMinor, detail.fee.currency) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.detailBuyerFee')">{{ formatMoneyMinor(detail.fee.buyerServiceFeeMinor, detail.fee.currency) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.detailSellerCommission')">{{ formatMoneyMinor(detail.fee.sellerCommissionMinor, detail.fee.currency) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.detailSellerNet')">{{ formatMoneyMinor(detail.fee.sellerNetMinor, detail.fee.currency) }}</el-descriptions-item>
          <el-descriptions-item :label="t('admin.v2.orders.detailPlatformRevenue')">{{ formatMoneyMinor(detail.fee.platformRevenueMinor, detail.fee.currency) }}</el-descriptions-item>
        </el-descriptions>
        <p v-else class="v2-orders__note">{{ t('admin.v2.orders.detailNoFee') }}</p>

        <h4 class="v2-orders__detail-title">{{ t('admin.v2.orders.detailLinkedErrands') }}</h4>
        <p v-if="linkedErrandLoading" class="v2-orders__note">{{ t('admin.v2.common.loading') }}</p>
        <p v-else-if="linkedErrandError" class="v2-orders__phase--error">{{ linkedErrandError }}</p>
        <p v-else-if="linkedErrands.length === 0" class="v2-orders__note">{{ t('admin.v2.orders.detailNoErrand') }}</p>
        <el-table v-else :data="linkedErrands" size="small">
          <el-table-column :label="t('admin.v2.errand.colOrderNo')" min-width="150">
            <template #default="{ row }">{{ row.orderNo }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colState')" width="130">
            <template #default="{ row }">
              <el-tag :type="orderStateTag(row.state)">{{ orderStateText(row.state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colSource')" width="120">
            <template #default="{ row }">{{ errandSourceKindText(row.sourceKind) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.errand.colReward')" width="100" align="right">
            <template #default="{ row }">{{ formatMoneyMinor(row.rewardAmountMinor, row.currency) }}</template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="150">
            <template #default="{ row }">{{ formatRfc3339(row.createdAt) }}</template>
          </el-table-column>
        </el-table>

        <h4 class="v2-orders__detail-title">{{ t('admin.v2.orders.detailTimeline') }}</h4>
        <el-table :data="detail.timeline" size="small" class="v2-orders__timeline">
          <el-table-column prop="action" label="action" min-width="170" />
          <el-table-column :label="t('admin.v2.orders.detailStates')" min-width="230">
            <template #default="{ row }">
              {{ row.orderStateFrom }} → {{ row.orderStateTo }} ·
              {{ row.paymentStateFrom }} → {{ row.paymentStateTo }}
            </template>
          </el-table-column>
          <el-table-column :label="t('admin.v2.orders.detailOperator')" width="130">
            <template #default="{ row }">{{ row.operatorRole }} · {{ shortId(row.operatorId) }}</template>
          </el-table-column>
          <el-table-column prop="reason" :label="t('admin.v2.orders.detailReason')" min-width="180" />
          <el-table-column :label="t('admin.v2.common.colCreatedAt')" width="150">
            <template #default="{ row }">{{ formatRfc3339(row.movedAt) }}</template>
          </el-table-column>
        </el-table>
      </template>
    </el-drawer>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <p class="v2-orders__dialog-fact">
        {{ t('admin.v2.orders.dialogOrder') }} {{ activeRow?.orderId }} · {{ bizTypeText(activeRow?.bizType ?? '') }} ·
        {{ orderStateText(activeRow?.state) }} · {{ t('admin.v2.orders.colAmount') }} {{ activeRow ? formatMoneyMinor(activeRow.amountMinor, activeRow.currency) : '—' }}
      </p>
      <el-alert
        v-if="activeNotice"
        class="v2-orders__alert"
        type="warning"
        :closable="false"
        :title="activeNotice"
      />
      <el-form>
        <el-form-item :label="t('admin.v2.orders.labelApprovalId')">
          <el-select v-model="approvalId" filterable clearable allow-create default-first-option
                     :loading="approvalLoading" class="v2-orders__approval-select"
                     :placeholder="t('admin.v2.orders.approvalPlaceholder')">
            <el-option v-for="option in approvalOptions" :key="option.id" :value="option.id"
                       :label="approvalOptionLabel(option)" />
          </el-select>
          <p class="v2-orders__approval-hint">
            {{ t('admin.v2.orders.approvalHint') }}
            <a class="v2-orders__approval-link" href="/v2/approvals">{{ t('admin.v2.orders.approvalCreate') }}</a>
          </p>
        </el-form-item>
        <el-form-item :label="t('admin.v2.orders.labelOtpCode')">
          <!-- P1-05：订单资金强操作强制二次因子；验证码经 X-MFA-Code 头发送。 -->
          <el-input v-model="otpCode" maxlength="16" :placeholder="t('admin.v2.orders.otpPlaceholder')" />
        </el-form-item>
        <el-form-item :label="t('admin.v2.orders.labelReason')">
          <el-input v-model="reason" type="textarea" :rows="3" maxlength="500" :placeholder="t('admin.v2.orders.reasonPlaceholder')" />
        </el-form-item>
        <!-- 仲裁案号：裁决/执行都要按它寻址（契约 caseId）。列表行不下发它，故手工填并当场校验非空 -->
        <el-form-item v-if="isArbitrationAction(activeAction)" :label="t('admin.v2.orders.labelCaseId')">
          <el-input v-model="caseId" :placeholder="t('admin.v2.orders.caseIdPlaceholder')" />
        </el-form-item>
        <!-- 裁决结论：仅裁决动作需要；退款类结论必须同时给金额，其余结论带金额会被服务端 400 -->
        <el-form-item v-if="activeAction === 'RULE_ARBITRATION'" :label="t('admin.v2.orders.labelRuling')">
          <el-select v-model="ruling" :placeholder="t('admin.v2.orders.rulingPlaceholder')">
            <el-option v-for="option in RULING_OPTIONS" :key="option.value" :value="option.value" :label="option.label" />
          </el-select>
        </el-form-item>
        <el-form-item
          v-if="activeAction === 'FORCE_REFUND' || (activeAction === 'RULE_ARBITRATION' && isRefundRuling(ruling))"
          :label="t('admin.v2.orders.labelAmountMinor')"
        >
          <el-input v-model="amountMinor" :placeholder="t('admin.v2.orders.amountPlaceholder')" />
        </el-form-item>
      </el-form>
      <p class="v2-orders__dialog-note">
        {{ t('admin.v2.orders.currencyNote') }}
      </p>

      <template #footer>
        <el-button :disabled="list.busy.value" @click="dialogVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :disabled="list.busy.value" @click="confirm">{{ t('admin.v2.contentReview.confirmAction') }}</el-button>
      </template>
    </el-dialog>

    <!-- 沟通记录（IM 打磨 2026-10-24）：买卖双方私信会话正文；理由闸先于任何请求（查看即审计） -->
    <el-dialog v-model="conversationVisible" :title="t('admin.v2.orders.conversationTitle')" width="720px" append-to-body>
      <div v-if="!conversationUnlocked" class="v2-orders__conv-gate">
        <p class="v2-orders__note">{{ t('admin.v2.orders.conversationGateNote') }}</p>
        <el-input v-model="conversationReason" type="textarea" :rows="2" maxlength="500"
                  :placeholder="t('admin.v2.orders.conversationReasonPlaceholder')" />
        <el-button class="v2-orders__conv-unlock" type="warning"
                   :disabled="conversationReason.trim().length < 2 || conversationLoading"
                   @click="loadConversation">{{ t('admin.v2.orders.conversationUnlock') }}</el-button>
      </div>
      <template v-else>
        <p v-if="conversationRow" class="v2-orders__dialog-fact">
          {{ t('admin.v2.orders.conversationParties', { buyer: shortId(conversationRow.buyerUserId), seller: shortId(conversationRow.sellerUserId) }) }}
        </p>
        <p v-if="conversationLoading" class="v2-orders__note">{{ t('admin.v2.common.loading') }}</p>
        <p v-else-if="conversationError" class="v2-orders__phase--error v2-orders__conv-error">{{ conversationError }}</p>
        <el-empty v-else-if="conversationMessages.length === 0" :description="t('admin.v2.orders.conversationEmpty')" />
        <div v-else class="v2-orders__conv-messages">
          <div
            v-for="message in conversationMessages"
            :key="message.id"
            class="v2-orders__conv-message"
            :class="{ 'v2-orders__conv-message--destroyed': message.destroyedAt }"
          >
            <div class="v2-orders__conv-message-meta">
              <span>{{ conversationSenderLabel(message.senderId) }}</span>
              <span>{{ formatRfc3339(message.sentAt) || '—' }}</span>
              <el-tag v-if="message.destroyedAt" size="small" type="info">{{ t('admin.v2.orders.conversationDestroyed') }}</el-tag>
              <el-tag v-else-if="message.readAt" size="small" type="success">{{ t('admin.v2.orders.conversationRead') }}</el-tag>
            </div>
            <p class="v2-orders__conv-message-body">{{ message.body ?? '' }}</p>
          </div>
        </div>
      </template>
      <template #footer>
        <el-button :disabled="conversationLoading" @click="conversationVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
      </template>
    </el-dialog>

    <!-- 登记风险误判申诉（V4 6.4）：只记录申诉结论、不改写风险等级；一单一申诉 -->
    <el-dialog v-model="appealVisible" :title="t('admin.v2.orders.fileRiskAppeal')" width="560px" append-to-body>
      <p class="v2-orders__dialog-fact">{{ t('admin.v2.orders.riskAppealTarget', { orderId: appealRow?.orderId ?? '' }) }}</p>
      <el-input v-model="appealReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                :placeholder="t('admin.v2.orders.riskAppealReasonPlaceholder')" />
      <p v-if="appealError" class="v2-orders__phase--error">{{ appealError }}</p>
      <template #footer>
        <el-button :disabled="appealSubmitting" @click="appealVisible = false">{{ t('admin.v2.common.cancel') }}</el-button>
        <el-button type="primary" :loading="appealSubmitting" @click="submitAppeal">
          {{ t('admin.v2.contentReview.confirmAction') }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 平行实现：订单管理（Admin 端，二手 + 跑腿统一视图）。
 *
 * 服务端事实（出处见 shared/capability.ts，均为读码核对）：
 *  - 五个强动作**全部**要求 approvalId（`requireApprovalText` 在每个分支上），缺位 409；
 *    本页因此把 approvalId 设为必填，而不是"留空让它 409"。
 *  - FORCE_REFUND 还要求 amountMinor（`requireAmount`），币种缺省按订单币种；
 *    客户端只挡"明显超过订单金额"的那一类，可退余额（已退过一部分）由服务端裁决。
 *  - 跑腿的 FORCE_RELEASE_ESCROW 显式 503：骑手收入随完成动作自动投递结算命令，
 *    没有独立放款入口 —— 按钮对该类行禁用并给理由。
 *  - 列表的 bizType/state 都进 SQL（联合派生表上 biz_type 是常量列、state 是两表各自 order_state 的别名）；
 *    state 的值域是两台状态机的并集，所以选了"另一台机器"的状态就是空页——这不是筛不动，是真没有那种行。
 * 金额一律按 `*Minor` 整数处理：输入解析用 Number.isInteger 卡住，禁止浮点参与资金展示。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { ElMessage } from 'element-plus'
import { actOnOrder, getAdminOrderDetail, listAdminErrandOrders, listAdminOrders, listApprovals, listOrderConversation, fileErrandRiskAppeal, type AdminOrderConversationView, type AdminApproval, type AdminApprovalCreateRequest } from '../../api/admin'
import { capabilityNotice, isBlockedAction, orderActionKey } from '../shared/capability'
import {
  ORDER_BIZ_TYPE_DOMAIN,
  ORDER_STATE_DOMAIN,
  bizTypeText,
  formatMoneyMinor,
  formatRfc3339,
  orderStateTag,
  orderStateText,
  errandSourceKindText,
} from '../shared/format'
import { describeActionFailure, presentError } from '../shared/errors'
import { useCursorList } from '../shared/useCursorList'
import { useExportJob } from '../shared/useExportJob'
import type { components } from '@api-schema'

type Schemas = components['schemas']
type OrderRow = Schemas['AdminOrderRecord']
type OrderAction = Schemas['AdminOrderActionRequest']['action']
type BizType = Schemas['AdminOrderActionRequest']['bizType']

const actions: OrderAction[] = ['FORCE_REFUND', 'FORCE_RELEASE_ESCROW', 'FORCE_COMPLETE', 'FORCE_CANCEL', 'CLOSE',
  'RULE_ARBITRATION', 'EXECUTE_ARBITRATION']

const { t } = useI18n()

/**
 * 七格动作的文案全量登记（契约 {@code AdminOrderActionRequest.action} 七值）。
 *
 * <b>仲裁裁决 / 执行本轮接入</b>：这两格另需 {@code caseId}（案号）与 {@code ruling}（裁决结论），
 * 退款类裁决还要 {@code amountMinor}——弹窗先补齐这四格再放按钮，否则就是点了必然 400 的假按钮。
 * 案号取自订单的仲裁案卷（小程序端"发起仲裁"后，订单视图的 {@code arbitrationCaseId}）：
 * 本页的列表行不下发它（案卷是密文，读网关无法投影），所以弹窗里手工填、并当场校验非空。
 * 跑腿行没有仲裁用例，服务端对该动作直接 400，故经能力登记表按住（见 shared/capability.ts）。
 */
const ACTION_LABEL: Record<OrderAction, string> = {
  FORCE_REFUND: t('admin.v2.orders.actionForceRefund'),
  FORCE_RELEASE_ESCROW: t('admin.v2.orders.actionRelease'),
  FORCE_COMPLETE: t('admin.v2.orders.actionForceComplete'),
  FORCE_CANCEL: t('admin.v2.orders.actionForceCancel'),
  CLOSE: t('admin.v2.orders.actionClose'),
  RULE_ARBITRATION: t('admin.v2.orders.actionArbitrate'),
  EXECUTE_ARBITRATION: t('admin.v2.orders.actionEnforce'),
}

type ArbitrationRuling = Schemas['ArbitrationRuling']

/** 仲裁类动作：弹窗要多收案号（裁决再多收裁决结论，退款类结论另收金额）。 */
const ARBITRATION_ACTIONS: readonly OrderAction[] = ['RULE_ARBITRATION', 'EXECUTE_ARBITRATION']

/**
 * 契约 {@code ArbitrationRuling} 六值全量映射（与 {@code ArbitrationCase.Ruling} 逐字同序）：
 * 只有 REFUND_FULL / REFUND_PARTIAL 产生退款，其余四值携带 amountMinor 会被服务端 400 拒绝。
 * MEDIATED（调解结案）是 2026-11-14 新增：双方已和解、平台不强制退款、不动资金。
 */
const RULING_OPTIONS: readonly { value: ArbitrationRuling; label: string }[] = [
  { value: 'CONTINUE_PERFORMANCE', label: t('admin.v2.orders.rulingContinue') },
  { value: 'REFUND_FULL', label: t('admin.v2.orders.rulingRefundAll') },
  { value: 'REFUND_PARTIAL', label: t('admin.v2.orders.rulingRefundPart') },
  { value: 'RELEASE_ESCROW', label: t('admin.v2.orders.rulingReleaseAll') },
  { value: 'MEDIATED', label: t('admin.v2.orders.rulingMediated') },
  { value: 'DISMISS_CLAIM', label: t('admin.v2.orders.rulingReject') },
]

/** 产生退款的裁决结论：只有这两个可以且必须携带 amountMinor。 */
const REFUND_RULINGS: readonly ArbitrationRuling[] = ['REFUND_FULL', 'REFUND_PARTIAL']

/** 契约/服务端都不接受浮点分：这条正则在输入框层面先把非整数拦掉。 */
const INTEGER_MINOR = /^\d+$/

const bizTypeFilter = ref<'' | BizType>('')
const stateFilter = ref<'' | Schemas['AdminOrderState']>('')

const list = useCursorList<OrderRow, { bizType?: BizType; state?: Schemas['AdminOrderState'] }>({
  fetchPage: (query) => listAdminOrders(query),
  filter: () => ({
    bizType: bizTypeFilter.value === '' ? undefined : bizTypeFilter.value,
    state: stateFilter.value === '' ? undefined : stateFilter.value,
  }),
})

/** 全量 Excel 异步导出（ORDERS）+ 导出记录抽屉。 */
const excel = useExportJob()
const exportDrawerVisible = ref(false)
function openExportDrawer(): void {
  exportDrawerVisible.value = true
  void excel.refreshRecords()
}

// 订单工作台详情（M2）：二手订单才有五轴详情端点；加载失败如实显示，不摆空表冒充"无记录"。
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<Schemas['AdminOrderDetail'] | null>(null)

/**
 * 关联跑腿单（V154 来源联动）：这笔二手交易叫过的跑腿单。
 *
 * <p>查询走管理端跑腿列表的来源反查面（sourceOrderId），**不做任何金额推断**——跑腿费与商品款
 * 是两笔互不驱动的钱，这里只是把两套单号摆在一起，方便客服判断"东西到底是谁在搬、搬到哪了"。
 * 反查失败如实显示失败，不摆空表冒充"这单没叫跑腿"。
 */
const linkedErrands = ref<Schemas['AdminErrandOrderRow'][]>([])
const linkedErrandLoading = ref(false)
const linkedErrandError = ref('')

async function loadLinkedErrands(secondhandOrderId: string): Promise<void> {
  linkedErrandLoading.value = true
  linkedErrandError.value = ''
  linkedErrands.value = []
  try {
    const page = await listAdminErrandOrders({ sourceOrderId: secondhandOrderId, limit: 20 })
    linkedErrands.value = page.items
  } catch (cause) {
    linkedErrandError.value = describeActionFailure(cause)
  } finally {
    linkedErrandLoading.value = false
  }
}

async function openDetail(row: OrderRow): Promise<void> {
  if (row.bizType !== 'SECONDHAND') return
  detailVisible.value = true
  detail.value = null
  detailError.value = ''
  detailLoading.value = true
  linkedErrands.value = []
  linkedErrandError.value = ''
  try {
    detail.value = await getAdminOrderDetail(row.orderId)
  } catch (cause) {
    detailError.value = describeActionFailure(cause)
  } finally {
    detailLoading.value = false
  }
  // 详情主体先落地再查关联跑腿：来源反查失败不该连带把订单详情也打成失败态
  await loadLinkedErrands(row.orderId)
}

/**
 * 两枚下拉都进 SQL 了 ⇒ 改条件必须重新打服务端：本地谓词时代可以"就地把已加载行再过一遍"，
 * 现在那样做只会让页面上的行与游标所属的条件不一致（下一页是在旧条件下排出来的）。
 */
watch([bizTypeFilter, stateFilter], () => void list.reload())

function asRow(row: unknown): OrderRow {
  return row as OrderRow
}

function shortId(value: string | undefined): string {
  if (!value) return '—'
  // 租户号可能只有 3~5 位：短值原样返回，别给「101…」这种伪省略。
  return value.length > 12 ? `${value.slice(0, 8)}…` : value
}

/** 参与人仍用前 8 位避免挤行；订单号在日期前缀后换行，整串两行展示，不截成同一前缀。 */
function orderIdParts(value: string | undefined): [string, string] {
  if (!value) return ['—', '']
  return value.length > 16 ? [value.slice(0, 11), value.slice(11)] : [value, '']
}

/** 120px 列放不下完整时间戳：日期一行、时刻一行；完整值仍由 formatRfc3339 统一口径。 */
function timeParts(value: string | null | undefined): { date: string; time: string } | null {
  const text = formatRfc3339(value ?? undefined)
  if (!text) return null
  const [date, time = ''] = text.split(' ')
  return { date, time }
}

/** 已退金额是可选事实：不下发就显示「未下发」，不能补 0（0 与"没退过款"在资金页是两件事）。 */
function refundedText(row: OrderRow): string {
  return row.refundedAmountMinor === undefined ? t('admin.v2.common.notIssued') : formatMoneyMinor(row.refundedAmountMinor, row.currency)
}

function isOrderActionBlocked(action: OrderAction, bizType: string): boolean {
  // bizType=VIP 是会员支付单，不是订单：契约 AdminOrderActionRequest 的 bizType 枚举刻意不含 VIP
  // （退款走会员退款端点），服务端对这些动作只会 400，所以行上一律按住不放。
  if (bizType === 'VIP') {
    return true
  }
  return isBlockedAction(orderActionKey(action, bizType))
}

/**
 * 导出当前已加载行为 CSV（纯前端 Blob 下载）。
 *
 * 只导出**当前页已加载的行**（list.rows.value）——不额外拉全量：服务端导出任务已由
 * audit-logs 页的「新导出」入口承接（POST /api/v2/admin/exports），本按钮是给管理员
 * 快速留档当前筛选结果用的，不冒充服务端全量导出。
 * BOM(\uFEFF) 让 Excel 直接打开时中文不乱码；字段含逗号/引号/换行时按 RFC4180 加引号转义。
 */
function csvCell(value: unknown): string {
  if (value === null || value === undefined || value === '') return ''
  const text = String(value)
  if (/[",\n\r]/.test(text)) {
    return `"${text.replace(/"/g, '""')}"`
  }
  return text
}

function onExportCsv(): void {
  const rows = list.rows.value
  if (rows.length === 0) return
  const header = [
    t('admin.v2.orders.colOrderId'),
    t('admin.v2.orders.colBiz'),
    t('admin.v2.common.colState'),
    t('admin.v2.orders.colAmount'),
    t('admin.v2.orders.colRefunded'),
    t('admin.v2.orders.colParties'),
    t('admin.v2.common.colTenant'),
    t('admin.v2.common.colCreatedAt'),
  ]
  const lines = rows.map((row) => {
    const r = asRow(row)
    return [
      r.orderId,
      bizTypeText(r.bizType),
      orderStateText(r.state),
      formatMoneyMinor(r.amountMinor, r.currency),
      refundedText(r),
      `${shortId(r.buyerUserId)} / ${shortId(r.sellerUserId)} / ${shortId(r.riderUserId)}`,
      r.tenantId,
      r.createdAt,
    ].map(csvCell).join(',')
  })
  const csv = '﻿' + header.map(csvCell).join(',') + '\n' + lines.join('\n')
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
  const url = URL.createObjectURL(blob)
  const stamp = new Date().toISOString().replace(/[:.]/g, '-')
  const a = document.createElement('a')
  a.href = url
  a.download = `orders-${stamp}.csv`
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
  ElMessage.success(t('admin.v2.orders.exported', { count: rows.length }))
}

const dialogVisible = ref(false)
const activeRow = ref<OrderRow | null>(null)
const activeAction = ref<OrderAction | null>(null)
const approvalId = ref('')
const otpCode = ref('')
const reason = ref('')
const amountMinor = ref('')
/** 仲裁案号：契约 caseId（裁决/执行必填）。列表行不下发它，弹窗里由管理员填入。 */
const caseId = ref('')
/** 裁决结论：契约 ruling（仅 RULE_ARBITRATION 必填）。 */
const ruling = ref<ArbitrationRuling | ''>('')

/**
 * 审批单候选（V129）：对话框按"本单 + 当前动作 + APPROVED"从审批中心拉取，
 * 下拉里只出现服务端确认可用的单；金额在 prepare() 里与本次提交的金额做最后一次对账。
 * allow-create 保留"手工粘贴审批单 ID"的通道（例如审批刚生成、列表还没刷新）。
 */
const approvalOptions = ref<AdminApproval[]>([])
const approvalLoading = ref(false)
/** 请求代次：快速关单再开另一单时，慢回的第一单候选不能覆盖第二单。 */
let approvalOptionsGeneration = 0

/** 订单动作 → 审批动作码（与 AdminAuditService.SensitiveAction 的订单族逐字对齐）。 */
const APPROVAL_ACTION_OF: Record<OrderAction, AdminApprovalCreateRequest['action']> = {
  FORCE_REFUND: 'FORCE_REFUND',
  FORCE_RELEASE_ESCROW: 'ESCROW_RELEASE',
  FORCE_COMPLETE: 'ORDER_FORCE_COMPLETE',
  FORCE_CANCEL: 'ORDER_FORCE_CANCEL',
  CLOSE: 'ORDER_CLOSE',
  RULE_ARBITRATION: 'ARBITRATION_RULE',
  EXECUTE_ARBITRATION: 'ARBITRATION_EXECUTE',
}

function approvalOptionLabel(option: AdminApproval): string {
  const amount = option.amountMinor === undefined
    ? t('admin.v2.orders.approvalNoAmount')
    : formatMoneyMinor(option.amountMinor, option.currency ?? 'CNY')
  return `${option.id.slice(0, 8)} · ${amount} · ${option.requestedBy.slice(0, 8)}`
}

async function loadApprovalOptions(row: OrderRow, action: OrderAction): Promise<void> {
  const generation = ++approvalOptionsGeneration
  approvalLoading.value = true
  approvalOptions.value = []
  try {
    const page = await listApprovals({
      state: 'APPROVED',
      action: APPROVAL_ACTION_OF[action],
      targetId: row.orderId,
      limit: 100,
    })
    if (generation !== approvalOptionsGeneration) return
    approvalOptions.value = page.items
  } catch {
    // 候选列表只是便利：拉不到时保留手工粘贴通道，服务端仍会逐格校验；不把页面变成错误态。
    if (generation === approvalOptionsGeneration) approvalOptions.value = []
  } finally {
    if (generation === approvalOptionsGeneration) approvalLoading.value = false
  }
}

function isArbitrationAction(action: OrderAction | null): boolean {
  return action !== null && ARBITRATION_ACTIONS.includes(action)
}

function isRefundRuling(value: ArbitrationRuling | ''): boolean {
  return value !== '' && REFUND_RULINGS.includes(value)
}

const dialogTitle = computed(() => `${activeAction.value ? ACTION_LABEL[activeAction.value] : ''}`)
const activeNotice = computed(() => {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return ''
  return capabilityNotice(orderActionKey(action, row.bizType)) ?? ''
})

function openAction(row: OrderRow, action: OrderAction): void {
  const blocked = capabilityNotice(orderActionKey(action, row.bizType))
  if (blocked) {
    ElMessage.warning(t('admin.v2.orders.actionNotAssembled', { blocked: blocked }))
    return
  }
  activeRow.value = row
  activeAction.value = action
  approvalId.value = ''
  otpCode.value = ''
  reason.value = ''
  amountMinor.value = String(row.amountMinor)
  caseId.value = ''
  ruling.value = ''
  approvalOptions.value = []
  dialogVisible.value = true
  void loadApprovalOptions(row, action)
}

/** 行内「更多操作」菜单命令分发：沟通记录/风险申诉先走各自闸门，其余按订单动作处理。 */
function rowCommand(row: OrderRow) {
  return (command: string | number | object): void => {
    const cmd = String(command)
    if (cmd === 'CONVERSATION') {
      openConversation(row)
      return
    }
    if (cmd === 'APPEAL') {
      openAppeal(row)
      return
    }
    if (actions.includes(cmd as OrderAction)) openAction(row, cmd as OrderAction)
  }
}

/**
 * 整数分金额校验（强制退款与"退款类裁决"共用同一口径）：
 * 非整数分、非正数、超过订单额三类一律挡在本地，发出去只会换回 400。
 */
function parseAmountMinor(raw: string, row: OrderRow, label: string):
{ ok: true; minor: number } | { ok: false; warning: string } {
  const trimmed = raw.trim()
  if (!INTEGER_MINOR.test(trimmed)) return { ok: false as const, warning: t('admin.v2.orders.amountNotInteger', { label: label }) }
  const minor = Number(trimmed)
  if (minor <= 0) return { ok: false as const, warning: t('admin.v2.orders.amountNotPositive', { label: label }) }
  if (minor > row.amountMinor) {
    return { ok: false as const, warning: t('admin.v2.orders.amountExceedsOrder', { label: label, total: formatMoneyMinor(row.amountMinor, row.currency) }) }
  }
  return { ok: true as const, minor }
}

/**
 * 校验顺序即"先挡住必然 400/409 的那一类"：
 * approvalId → reason 长度 → 仲裁案号/裁决结论 → 金额（整数分、不超订单金额、必须为正）。
 * 任一不过都直接返回，相位不会被带进 submitting。
 */
function prepare(): { ok: true; body: Schemas['AdminOrderActionRequest'] } | { ok: false; warning: string } {
  const row = activeRow.value
  const action = activeAction.value
  if (!row || !action) return { ok: false as const, warning: t('admin.v2.orders.noSelection') }
  // 会员支付单（bizType=VIP）不在 AdminOrderActionRequest 的 bizType 枚举里：行上按钮已经按住，
  // 这里再挡一次，避免绕过按钮直接提交时把 VIP 塞进只接受两张订单表的请求体。
  if (row.bizType === 'VIP') {
    return { ok: false as const, warning: t('admin.v2.orders.vipNoAction') }
  }
  // 属性收窄在后续 `t()` 调用后不可靠：显式落到两枚字面量类型，保证请求体只可能是两张订单表。
  const bizType: 'SECONDHAND' | 'ERRAND' = row.bizType === 'SECONDHAND' ? 'SECONDHAND' : 'ERRAND'

  const approval = approvalId.value.trim()
  if (approval === '') {
    return { ok: false as const, warning: t('admin.v2.orders.forceNeedApproval') }
  }
  const text = reason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: t('admin.v2.orders.reasonTooShort') }
  if (text.length > 500) return { ok: false as const, warning: t('admin.v2.orders.reasonTooLong') }

  const body: Schemas['AdminOrderActionRequest'] = {
    orderId: row.orderId,
    bizType,
    action,
    reason: text,
    approvalId: approval,
  }
  if (action === 'FORCE_REFUND') {
    const amount = parseAmountMinor(amountMinor.value, row, t('admin.v2.orders.labelRefundAmount'))
    if (!amount.ok) return { ok: false as const, warning: amount.warning }
    body.amountMinor = amount.minor
    body.currency = row.currency
  }
  if (isArbitrationAction(action)) {
    const caseText = caseId.value.trim()
    if (caseText === '') {
      return { ok: false as const, warning: t('admin.v2.orders.caseIdRequired') }
    }
    body.caseId = caseText
    if (action === 'RULE_ARBITRATION') {
      const chosen = ruling.value
      if (chosen === '') return { ok: false as const, warning: t('admin.v2.orders.rulingRequired') }
      body.ruling = chosen
      // 只有退款类结论携带金额；其余三值带金额会被服务端按"不产生退款"400 拒回。
      if (isRefundRuling(chosen)) {
        const amount = parseAmountMinor(amountMinor.value, row, t('admin.v2.orders.labelRulingRefund'))
        if (!amount.ok) return { ok: false as const, warning: amount.warning }
        body.amountMinor = amount.minor
        body.currency = row.currency
      }
    }
  }
  // 审批单金额与本次提交金额的本地对账：服务端执行时还会再比一次（ADMIN_ACTION_REQUIRES_APPROVAL），
  // 这里先挡是为了不让管理员点完才收到 409。allow-create 手填的 ID 不在候选里，交给服务端判。
  const selected = approvalOptions.value.find((item) => item.id === approval)
  if (selected) {
    const expectedAmount = body.amountMinor ?? null
    if ((selected.amountMinor ?? null) !== expectedAmount) {
      return {
        ok: false as const,
        warning: t('admin.v2.orders.approvalAmountMismatch', {
          approval: selected.amountMinor === undefined
            ? t('admin.v2.orders.approvalNoAmount')
            : formatMoneyMinor(selected.amountMinor, selected.currency ?? 'CNY'),
          expected: expectedAmount === null
            ? t('admin.v2.orders.approvalNoAmount')
            : formatMoneyMinor(expectedAmount, body.currency ?? row.currency),
        }),
      }
    }
  }
  return { ok: true as const, body }
}

async function confirm(): Promise<void> {
  if (!activeRow.value || !activeAction.value || list.phase.value === 'submitting') return
  const prepared = prepare()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const otp = otpCode.value.trim()
  if (otp === '') {
    ElMessage.warning(t('admin.v2.orders.otpRequired'))
    return
  }
  const result = await list.runAction(() => actOnOrder(prepared.body, otp))
  if (!result.ok) {
    // 409/并发冲突 = 别人先动了这条订单：**先如实重拉列表，再说"已刷新"**。本页此前只弹提示
    // 不重拉，配上错误层那句"（列表已刷新…）"就是对管理员说谎（P1-5）：他以为看到的是最新数据，
    // 对着旧行再提交继续 409。与 sla-tasks / risk-appeals / withdrawals / verification-review 同做法。
    // 非冲突路径不重拉、也不说"已刷新"——**事实性断言只在真的做过之后才说**。
    if (presentError(result.cause).kind === 'conflict') {
      await list.reload()
      ElMessage.error(t('admin.v2.orders.conflictReloaded'))
    } else {
      ElMessage.error(describeActionFailure(result.cause))
    }
    return
  }
  dialogVisible.value = false
  activeRow.value = null
  activeAction.value = null
  ElMessage.success(receiptText(result.value))
  await list.reload()
}

/**
 * NO_OP 是结算命令的同键重放（DUPLICATE），必须显式说出来：
 * 管理员把它读成"已执行"就会以为钱动了两次。
 */
function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  if (receipt.state === 'NO_OP') return t('admin.v2.orders.idempotentNoop')
  if (receipt.state === 'REJECTED') return t('admin.v2.orders.fundsRejected', { detail: receipt.message ?? receipt.state })
  const audit = receipt.auditLogId ?? ''
  return t('admin.v2.orders.acceptedWithAudit', {
    state: receipt.state,
    audit: audit === ''
      ? t('admin.v2.orders.auditNotBackfilled')
      : t('admin.v2.orders.auditPrefix', { audit }),
  })
}

// ── 沟通记录（IM 打磨 2026-10-24）：二手买卖家私信会话，理由闸 → 单次拉取（≤200 条正序） ──
type ConversationMessage = AdminOrderConversationView['messages'][number]

const conversationVisible = ref(false)
const conversationRow = ref<OrderRow | null>(null)
const conversationReason = ref('')
const conversationUnlocked = ref(false)
const conversationLoading = ref(false)
const conversationError = ref('')
const conversationMessages = ref<ConversationMessage[]>([])

function openConversation(row: OrderRow): void {
  if (row.bizType !== 'SECONDHAND') return
  conversationRow.value = row
  conversationReason.value = ''
  conversationUnlocked.value = false
  conversationError.value = ''
  conversationMessages.value = []
  conversationVisible.value = true
}

/** 理由闸放行后才发请求：查看即审计（SECONDHAND_ORDER_CHAT_VIEW），失败如实展示错误态。 */
async function loadConversation(): Promise<void> {
  const row = conversationRow.value
  if (!row) return
  const reason = conversationReason.value.trim()
  if (reason.length < 2) return
  conversationLoading.value = true
  conversationError.value = ''
  try {
    const view = await listOrderConversation(row.orderId, reason)
    conversationMessages.value = view.messages ?? []
    conversationUnlocked.value = true
  } catch (cause) {
    conversationError.value = describeActionFailure(cause)
  } finally {
    conversationLoading.value = false
  }
}

/** 发送方归属：buyerUserId 一致 → 买家，否则卖家；缺 senderId（历史行）按卖家呈现并留空判定。 */
function conversationSenderLabel(senderId: string | undefined): string {
  if (senderId && conversationRow.value && senderId === conversationRow.value.buyerUserId) {
    return t('admin.v2.orders.conversationBuyer')
  }
  return t('admin.v2.orders.conversationSeller')
}

// ── 登记风险误判申诉（V4 6.4）：一单一申诉；只记录结论，不改写风险等级 ──
const appealVisible = ref(false)
const appealRow = ref<OrderRow | null>(null)
const appealReason = ref('')
const appealSubmitting = ref(false)
const appealError = ref('')

function openAppeal(row: OrderRow): void {
  if (row.bizType !== 'ERRAND') return
  appealRow.value = row
  appealReason.value = ''
  appealError.value = ''
  appealVisible.value = true
}

async function submitAppeal(): Promise<void> {
  const row = appealRow.value
  if (!row || appealSubmitting.value) return
  const reason = appealReason.value.trim()
  if (reason.length < 2 || reason.length > 500) {
    appealError.value = t('admin.v2.orders.riskAppealReasonInvalid')
    return
  }
  appealSubmitting.value = true
  appealError.value = ''
  try {
    await fileErrandRiskAppeal(row.orderId, { reason })
    appealVisible.value = false
    ElMessage.success(t('admin.v2.orders.riskAppealSubmitted'))
  } catch (cause) {
    appealError.value = describeActionFailure(cause)
  } finally {
    appealSubmitting.value = false
  }
}

defineExpose({
  list,
  bizTypeFilter,
  stateFilter,
  dialogVisible,
  activeRow,
  activeAction,
  approvalId,
  reason,
  amountMinor,
  caseId,
  ruling,
  actions,
  RULING_OPTIONS,
  isArbitrationAction,
  isRefundRuling,
  shortId,
  refundedText,
  isOrderActionBlocked,
  openAction,
  rowCommand,
  prepare,
  confirm,
  receiptText,
  onExportCsv,
  csvCell,
  detailVisible,
  detailLoading,
  detailError,
  detail,
  linkedErrands,
  linkedErrandLoading,
  linkedErrandError,
  openDetail,
  conversationVisible,
  conversationRow,
  conversationReason,
  conversationUnlocked,
  conversationLoading,
  conversationError,
  conversationMessages,
  openConversation,
  loadConversation,
  conversationSenderLabel,
  appealVisible,
  appealRow,
  appealReason,
  appealSubmitting,
  appealError,
  openAppeal,
  submitAppeal,
})

onMounted(() => {
  void list.reload()
})
</script>

<style scoped>
.v2-orders__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-orders__title {
  font-weight: 600;
}
.v2-orders__select {
  width: 140px;
}
.v2-orders__state {
  width: 200px;
}
/* 固定操作列收窄后只保留「详情 + 更多操作」两颗按钮，行高不因按钮换行而抖动。 */
.v2-orders__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
}
/* 参与人三行定高：买卖骑各占一行，行高不再随「有没有骑手」跳动；行距压到 16px 避免把整行撑到 70px。 */
.v2-orders__party {
  display: flex;
  flex-direction: column;
  gap: 0;
  font-size: 12px;
  line-height: 16px;
  color: var(--feige-text-secondary);
  font-variant-numeric: tabular-nums;
}
.v2-orders__id {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  white-space: nowrap;
}
/* 订单号是全表唯一的定位键，不再截成相同前缀：日期前缀后换行，整串读全。 */
.v2-orders__order-id {
  display: block;
  white-space: normal;
  line-height: 1.35;
}
.v2-orders__order-id span {
  display: block;
}
.v2-orders__time {
  display: flex;
  flex-direction: column;
  line-height: 18px;
  font-variant-numeric: tabular-nums;
}
.v2-orders__time-sub {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-orders__party em {
  margin-right: 4px;
  font-style: normal;
  font-weight: 500;
  color: var(--feige-text-secondary);
}
.v2-orders__note {
  margin: 0 0 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-orders__phase {
  padding: 48px 0;
  text-align: center;
  color: var(--feige-text-secondary);
}
.v2-orders__phase--error {
  color: var(--feige-danger-text);
}
.v2-orders__absent {
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-orders__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-orders__dialog-fact {
  margin: 0 0 12px;
  color: var(--feige-text-secondary);
  font-size: 13px;
}
.v2-orders__dialog-note {
  margin: 8px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-orders__alert {
  margin-bottom: 12px;
}
/* V129 审批单候选：审批下拉占满一行，提示与"去审批中心"链接贴在下方 */
.v2-orders__approval-select {
  width: 100%;
}
.v2-orders__approval-hint {
  margin: 4px 0 0;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-orders__approval-link {
  color: var(--el-color-primary);
  text-decoration: none;
}
/* 沟通记录对话框（IM 打磨 2026-10-24）：理由闸 + 聊天流（按发送方标注买家/卖家） */
.v2-orders__conv-gate {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.v2-orders__conv-unlock {
  align-self: flex-start;
}
.v2-orders__conv-error {
  padding: 16px 0;
  margin: 0;
}
.v2-orders__conv-messages {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 420px;
  overflow-y: auto;
}
.v2-orders__conv-message {
  border: 1px solid var(--feige-border-color);
  border-radius: 8px;
  padding: 8px 12px;
}
.v2-orders__conv-message--destroyed {
  background: var(--feige-surface-2);
}
.v2-orders__conv-message-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--feige-text-secondary);
  font-size: 12px;
}
.v2-orders__conv-message-meta span:first-child {
  font-weight: 600;
}
.v2-orders__conv-message-body {
  margin: 6px 0 0;
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
