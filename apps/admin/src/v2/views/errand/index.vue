<template>
  <div class="v2-errand">
    <el-card>
      <template #header>
        <div class="v2-errand__bar">
          <span class="v2-errand__title">跑腿工作台</span>
          <el-radio-group v-model="activeTab">
            <el-radio-button value="orders">订单</el-radio-button>
            <el-radio-button value="rescue">救援队列</el-radio-button>
          </el-radio-group>
          <el-button :disabled="activeList.busy.value" @click="refreshActive">刷新</el-button>
        </div>
      </template>

      <p class="v2-errand__note">
        倒计时与队列年龄按浏览器时钟折算（这两条列表路由不下发服务端时刻），仅供参考；
        处置裁决请以详情里的绝对时刻为准。
      </p>

      <div v-if="activeTab === 'orders'" class="v2-errand__filters">
        <el-select v-model="stateFilter" class="v2-errand__state" filterable>
          <el-option label="全部状态" value="" />
          <el-option v-for="value in ERRAND_STATE_DOMAIN" :key="value" :value="value"
                     :label="`${orderStateText(value)}（${value}）`" />
        </el-select>
        <el-select v-model="blockReasonFilter" class="v2-errand__reason" filterable>
          <el-option label="全部阻断原因" value="" />
          <el-option v-for="value in ERRAND_BLOCK_REASON_DOMAIN" :key="value" :value="value"
                     :label="blockReasonText(value)" />
        </el-select>
        <el-select v-model="riskLevelFilter" class="v2-errand__select">
          <el-option label="全部风险等级" value="" />
          <el-option v-for="value in ERRAND_RISK_LEVEL_DOMAIN" :key="value" :value="value"
                     :label="riskLevelText(value)" />
        </el-select>
        <span class="v2-errand__switch">
          <el-switch v-model="disputeOpenOnly" /> 仅争议进行中
        </span>
        <span class="v2-errand__switch">
          <el-switch v-model="pendingConfirmationOnly" /> 仅待确认（24 小时内到期）
        </span>
      </div>
      <div v-else class="v2-errand__filters">
        <el-select v-model="queueReason" class="v2-errand__reason" filterable>
          <el-option label="全部阻断原因" value="" />
          <!-- 救援队列里没有"无阻断"的行：按 NONE 筛是一个必然空页，不提供这个选项 -->
          <el-option v-for="value in queueReasonOptions" :key="value" :value="value"
                     :label="blockReasonText(value)" />
        </el-select>
        <span class="v2-errand__note">本校被阻断自动完结的订单，按自动完结截止升序（无截止的排最后）。</span>
      </div>

      <div v-if="activeList.phase.value === 'loading'" class="v2-errand__phase">加载中…</div>
      <div v-else-if="activeList.phase.value === 'error'" class="v2-errand__phase v2-errand__phase--error">
        <p>{{ activeList.errorText.value }}</p>
        <el-button @click="refreshActive">重试</el-button>
      </div>
      <el-empty v-else-if="activeList.phase.value === 'empty'"
                :description="activeTab === 'orders' ? '没有符合条件的跑腿订单' : '救援队列是空的：当前没有订单被阻断自动完结'" />

      <template v-else>
        <el-table :data="activeList.rows.value" class="v2-errand__table" @row-click="openDetail">
          <el-table-column label="订单号" min-width="150">
            <template #default="{ row }">{{ asRow(row).orderNo }}</template>
          </el-table-column>
          <el-table-column label="状态" width="130">
            <template #default="{ row }">
              <el-tag :type="orderStateTag(asRow(row).state)">{{ orderStateText(asRow(row).state) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="完成方式" width="130">
            <template #default="{ row }">
              <el-tag v-if="asRow(row).completionMethod" :type="completionMethodTag(asRow(row).completionMethod)">
                {{ completionMethodText(asRow(row).completionMethod) }}
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column label="阻断原因" width="120">
            <template #default="{ row }">
              <el-tag :type="blockReasonTag(asRow(row).blockReason)">{{ blockReasonText(asRow(row).blockReason) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="风险" width="90">
            <template #default="{ row }">
              <el-tag :type="riskLevelTag(asRow(row).riskLevel)">{{ riskLevelText(asRow(row).riskLevel) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="争议" width="100">
            <template #default="{ row }">{{ disputeStatusText(asRow(row).disputeStatus) }}</template>
          </el-table-column>
          <el-table-column label="赏金" width="100">
            <template #default="{ row }">{{ formatMoneyMinor(asRow(row).rewardAmountMinor, asRow(row).currency) }}</template>
          </el-table-column>
          <el-table-column v-if="activeTab === 'rescue'" label="已等待" width="110">
            <template #default="{ row }">{{ elapsedText(asRow(row).createdAt, nowTick) }}</template>
          </el-table-column>
          <el-table-column label="自动完结倒计时" min-width="130">
            <template #default="{ row }">
              <span v-if="asRow(row).autoCompleteDeadlineAt">剩余 {{ remainingText(asRow(row).autoCompleteDeadlineAt, nowTick) }}</span>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column label="创建时间" min-width="130">
            <template #default="{ row }">{{ formatRfc3339(asRow(row).createdAt) }}</template>
          </el-table-column>
        </el-table>

        <div v-if="activeList.hasMore.value" class="v2-errand__more">
          <el-button :loading="activeList.loadingMore.value" @click="activeList.loadMore()">加载更多</el-button>
        </div>
      </template>
    </el-card>

    <el-drawer v-model="drawerVisible" size="640px" title="跑腿订单处置详情">
      <div v-if="detailPhase === 'loading'" class="v2-errand__phase">详情加载中…</div>
      <div v-else-if="detailPhase === 'error'" class="v2-errand__phase v2-errand__phase--error">
        <p>{{ detailErrorText }}</p>
        <el-button :disabled="submitting" @click="reopenDetail">重试</el-button>
      </div>
      <el-empty v-else-if="detailPhase === 'empty' || !detail" description="未选中订单" />
      <template v-else>
        <el-descriptions :column="2" border title="基础信息">
          <el-descriptions-item label="订单号">{{ detail.orderNo }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="orderStateTag(detail.state)">{{ orderStateText(detail.state) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="完成方式">
            <el-tag v-if="detail.completionMethod" :type="completionMethodTag(detail.completionMethod)">
              {{ completionMethodText(detail.completionMethod) }}
            </el-tag>
            <span v-else>—（未完成）</span>
          </el-descriptions-item>
          <el-descriptions-item label="关单方式">
            {{ detail.closeKind ? closeKindText(detail.closeKind) : '—（仅取消单携带）' }}
          </el-descriptions-item>
          <el-descriptions-item label="阻断原因">
            <el-tag :type="blockReasonTag(detail.blockReason)">{{ blockReasonText(detail.blockReason) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="风险等级">
            <el-tag :type="riskLevelTag(detail.riskLevel)">{{ riskLevelText(detail.riskLevel) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="争议状态">{{ disputeStatusText(detail.disputeStatus) }}</el-descriptions-item>
          <el-descriptions-item label="赏金">{{ formatMoneyMinor(detail.rewardAmountMinor, detail.currency) }}</el-descriptions-item>
          <el-descriptions-item label="发布者">
            {{ detail.publisherId }}
            <el-button size="small" text type="primary"
                       @click="openProfile('publisher')">档案</el-button>
          </el-descriptions-item>
          <el-descriptions-item label="骑手">
            {{ detail.riderId ?? '—（未接单）' }}
            <el-button v-if="detail.riderId" size="small" text type="primary"
                       @click="openProfile('rider')">档案</el-button>
          </el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatRfc3339(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="要求送达">
            <template v-if="detail.serviceWindowEnd">{{ formatRfc3339(detail.serviceWindowEnd) }}</template>
            <template v-else>—（历史单无此事实）</template>
          </el-descriptions-item>
          <el-descriptions-item label="送达时间">{{ formatRfc3339(detail.deliveredAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="完成时间">{{ formatRfc3339(detail.completedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="自动完结截止">
            <template v-if="detail.autoCompleteDeadlineAt">
              {{ formatRfc3339(detail.autoCompleteDeadlineAt) }}
              （剩余 {{ remainingText(detail.autoCompleteDeadlineAt, nowTick) }}）
            </template>
            <template v-else>—</template>
          </el-descriptions-item>
          <el-descriptions-item label="乐观锁版本">{{ detail.version }}</el-descriptions-item>
          <el-descriptions-item label="订单 ID">{{ detail.id }}</el-descriptions-item>
        </el-descriptions>

        <!-- V74 物品与路线事实（跑腿单的处置上下文：送的是什么、从哪到哪、值多少） -->
        <h4 class="v2-errand__section">物品与路线（V74）</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item label="取货地点">{{ detail.pickupPoint ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="送达地点">{{ detail.deliverToPoint ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="物品类型">
            <template v-if="detail.itemType">{{ errandItemTypeText(detail.itemType) }}</template>
            <template v-else>—</template>
          </el-descriptions-item>
          <el-descriptions-item label="物品描述">{{ detail.itemDescription ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="价值声明">
            <template v-if="detail.itemValueMinor != null">
              {{ formatMoneyMinor(detail.itemValueMinor, detail.currency) }}（仅作丢损参考，不提供保价）
            </template>
            <template v-else>—（未声明）</template>
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">阶段证据（管理员视角：含全部状态）</h4>
        <p v-if="detail.evidence.length === 0" class="v2-errand__note">本订单暂无证据行。</p>
        <div v-for="group in evidenceGroups" :key="group.stage" class="v2-errand__evidence">
          <strong>{{ evidenceStageText(group.stage) }}</strong>
          <div v-for="item in group.items" :key="item.evidenceId" class="v2-errand__evidence-item">
            <el-tag :type="evidenceStatusTag(item.status)">{{ evidenceStatusText(item.status) }}</el-tag>
            <span v-if="item.rejectReason" class="v2-errand__reject">驳回原因：{{ item.rejectReason }}</span>
            <span>mediaId {{ item.mediaId }}</span>
            <span>上传人 {{ item.uploadedBy ?? '—' }}</span>
            <span>拍摄 {{ formatRfc3339(item.capturedAt) || '—（从未提交）' }}</span>
            <span>登记 {{ formatRfc3339(item.createdAt) }}</span>
          </div>
        </div>

        <h4 class="v2-errand__section">争议</h4>
        <el-descriptions :column="1" border>
          <el-descriptions-item label="状态">{{ disputeStatusText(detail.dispute.status) }}
            <span v-if="detail.dispute.kind">（{{ detail.dispute.kind === 'AWAITING_CONFIRMATION' ? '待确认期' : '售后期' }}）</span>
          </el-descriptions-item>
          <el-descriptions-item label="类别">{{ detail.dispute.category ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="描述">{{ detail.dispute.description ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="裁决结论">{{ detail.dispute.resolution ?? '—（未裁决）' }}</el-descriptions-item>
          <el-descriptions-item label="发起时间">{{ formatRfc3339(detail.dispute.openedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="裁决时间">{{ formatRfc3339(detail.dispute.resolvedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="裁决人">{{ detail.dispute.resolvedBy ?? '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">定位摘要</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item label="状态">
            <el-tag :type="locationStatusTag(detail.location.status)">{{ locationStatusText(detail.location.status) }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="异常原因">{{ detail.location.anomalyReason ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="展示坐标">
            {{ detail.location.displayLatitude ?? '—' }} / {{ detail.location.displayLongitude ?? '—' }}
            （服务端取整后的展示精度值，精确原值不出服务端）
          </el-descriptions-item>
          <el-descriptions-item label="定位同意">{{ detail.location.consented === true ? '已同意' : '无同意事实' }}</el-descriptions-item>
          <el-descriptions-item label="最近上报">{{ formatRfc3339(detail.location.lastReportAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="首点采集">{{ formatRfc3339(detail.location.firstCapturedAt) || '—' }}</el-descriptions-item>
          <el-descriptions-item label="轨迹保留截止">{{ formatRfc3339(detail.location.retentionExpiresAt) || '—' }}</el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">联系方式窗口</h4>
        <el-descriptions :column="1" border>
          <el-descriptions-item label="窗口">
            <template v-if="detail.phoneWindow">
              {{ formatRfc3339(detail.phoneWindow.visibleUntil) || '—（已关闭）' }}
              <span v-if="detail.phoneWindow.hiddenReason">；{{ detail.phoneWindow.hiddenReason }}</span>
            </template>
            <template v-else>从未开窗</template>
          </el-descriptions-item>
        </el-descriptions>

        <h4 class="v2-errand__section">收货码防护（码值不可见：服务端从不下发明文或哈希）</h4>
        <el-descriptions :column="2" border>
          <el-descriptions-item label="失败次数">
            {{ detail.receipt ? `${detail.receipt.attempts} / ${detail.receipt.maxAttempts}` : '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="锁定截止">{{ formatRfc3339(detail.receipt?.lockedUntil) || '未锁定' }}</el-descriptions-item>
          <el-descriptions-item label="管理员重置次数">{{ detail.receipt ? detail.receipt.resetCount : '—' }}</el-descriptions-item>
          <el-descriptions-item label="防护事实">
            {{ detail.receipt ? '在保（已签发收货码）' : '无（未签发或已完结，重置不可用）' }}
          </el-descriptions-item>
        </el-descriptions>

        <el-alert v-if="contactResult" class="v2-errand__alert" type="success" :closable="false">
          <template #title>
            敏感查看已审计：审计日志 {{ contactResult.auditLogId }}（发生时刻 {{ formatRfc3339(contactResult.occurredAt) }}）
          </template>
          <p class="v2-errand__contact-phone">
            {{ contactResultText(contactResult) }}
            <span v-if="contactResult.phone !== undefined">（{{ contactResult.masked ? '服务端已脱敏' : '明文，本次响应体只出现这一次' }}）</span>
          </p>
        </el-alert>

        <div class="v2-errand__actions">
          <!-- 禁用条件必须是 `!detail.receipt` 而不是 `=== null`：服务端 no receipt 时是
               Java null，而全局 NON_NULL 序列化会**把整个键省略** ⇒ 前端拿到 undefined，
               `undefined === null` 恒 false ⇒ 按钮从不被禁用（P1-2）。
               真值判断与服务端 Optional.empty 一一对应：无码行时 adminReset 抛
               ERRAND_RECEIPT_CODE_NOT_CONFIGURED，正是这里要挡住的场景。同页收货码区块
               （receipt ? … : '无（未签发或已完结，重置不可用）'）用的就是真值判断。 -->
          <el-button type="danger" :disabled="submitting || !detail.receipt"
                     @click="openReset">重置收货码</el-button>
          <el-button type="warning" :disabled="submitting"
                     @click="openContact">敏感查看联系方式</el-button>
          <!-- P0-2 补齐的三个裁决/风险动作：此前应用层实现完整但零入口。
               裁决按钮只在争议 OPEN 时可用（否则服务端状态机会拒绝）。 -->
          <el-button type="primary" :disabled="submitting || !disputeOpen"
                     @click="openDispute">裁决争议</el-button>
          <el-button :disabled="submitting" @click="openRisk">登记风险</el-button>
          <el-button type="danger" :disabled="submitting || !detail.riderId"
                     @click="openDefault">骑手违约回退</el-button>
          <span v-if="submitting" class="v2-errand__note">提交中…（动作进行期间整页按住，防止同一幂等键点两次）</span>
        </div>
      </template>
    <!-- 用户跑腿档案（E09）：敏感读取（reason 必填进审计），只含脱敏号 -->
    <el-dialog v-model="profileVisible" title="用户跑腿档案" width="520px" append-to-body>
      <div v-if="profileLoading">加载中…</div>
      <div v-else-if="profileError" class="v2-errand__phase v2-errand-config__error">{{ profileError }}</div>
      <template v-else-if="profile">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="用户">{{ profile.userId }}</el-descriptions-item>
          <el-descriptions-item label="句柄">{{ profile.handle ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="手机号">{{ profile.maskedPhone ?? '未绑定' }}</el-descriptions-item>
          <el-descriptions-item label="骑手">{{ profile.rider ? profile.rider.state : '非骑手' }}</el-descriptions-item>
          <el-descriptions-item label="发布过">{{ profile.errandStats.publishedCount }} 单</el-descriptions-item>
          <el-descriptions-item label="接过">{{ profile.errandStats.riddenCount }} 单</el-descriptions-item>
          <el-descriptions-item label="完成（发布）">{{ profile.errandStats.completedAsPublisher }}</el-descriptions-item>
          <el-descriptions-item label="完成（接单）">{{ profile.errandStats.completedAsRider }}</el-descriptions-item>
          <el-descriptions-item label="发起争议">{{ profile.errandStats.disputesOpened }}</el-descriptions-item>
          <el-descriptions-item label="审计时刻">{{ profile.auditedAt }}</el-descriptions-item>
        </el-descriptions>
        <p class="v2-errand__note">真实号码不出现在档案里；敏感查看联系方式请使用上方专用入口（逐次审计）。</p>
      </template>
      <template #footer>
        <el-button @click="profileVisible = false">关闭</el-button>
      </template>
    </el-dialog>
    </el-drawer>

    <el-dialog v-model="resetDialogVisible" title="重置收货码（敏感写操作）" width="520px">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ orderStateText(detail?.state) }} ·
        已失败 {{ detail?.receipt?.attempts ?? '—' }}/{{ detail?.receipt?.maxAttempts ?? '—' }} 次
      </p>
      <el-form>
        <el-form-item label="审批单 approvalId">
          <el-input v-model="resetApprovalId" placeholder="重置必须携带二次确认审批单（缺位服务端 409，本页不发这种请求）" />
        </el-form-item>
        <el-form-item label="重置理由">
          <el-input v-model="resetReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="2~500 字，写入操作审计" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        旧码立即作废；新明文码只经下单用户自己的端点可见，管理端永远收不到码值。
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="resetDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmReset">确认重置</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="contactDialogVisible" title="敏感查看联系方式" width="520px">
      <p class="v2-errand__dialog-fact">{{ detail?.orderNo }} · {{ orderStateText(detail?.state) }}</p>
      <el-form>
        <el-form-item label="查看哪一方">
          <el-radio-group v-model="contactParty">
            <el-radio value="publisher">发布者</el-radio>
            <el-radio value="rider" :disabled="!detail?.riderId">骑手{{ detail?.riderId ? '' : '（未接单）' }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="查看理由">
          <el-input v-model="contactReason" type="textarea" :rows="3" maxlength="200" show-word-limit
                    placeholder="2~200 字，写入操作审计" />
        </el-form-item>
        <el-form-item label="审批单 approvalId">
          <el-input v-model="contactApprovalId" placeholder="可选；策略要求审批而缺位时服务端 409" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        号码只出现在本次响应体，绝不写日志、不进审计摘要；查看事实（含 auditLogId）会回显在详情里。
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="contactDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmContact">确认查看</el-button>
      </template>
    </el-dialog>

    <!-- P0-2 裁决争议（待确认期 / 售后期共用一形：按 detail.dispute.kind 分流到不同端点） -->
    <el-dialog v-model="disputeDialogVisible" title="裁决争议（敏感写操作）" width="560px" :close-on-click-modal="false">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · {{ orderStateText(detail?.state) }} ·
        {{ detail?.dispute?.kind === 'POST_SALE' ? '售后期争议' : '待确认期异议' }} ·
        争议状态 {{ disputeStatusText(detail?.dispute?.status) }}
      </p>
      <el-form>
        <el-form-item label="裁决倾向">
          <el-radio-group v-model="disputeUpholdUser">
            <el-radio :value="true">支持用户{{ detail?.dispute?.kind === 'POST_SALE' ? '（还原完成态）' : '（回到待确认）' }}</el-radio>
            <el-radio :value="false">维持原判</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="裁决结论">
          <el-input v-model="disputeNote" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="2~500 字，写入操作审计" />
        </el-form-item>
        <el-form-item label="审批单 approvalId">
          <el-input v-model="disputeApprovalId" placeholder="裁决必须携带二次确认审批单（缺位服务端 409，本页不发这种请求）" />
        </el-form-item>
        <el-form-item label="处置理由">
          <el-input v-model="disputeReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="2~500 字，写入操作审计" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        并发裁决由服务端 CAS 单胜，败方 409；本页不静默重试。
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="disputeDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmDispute">确认裁决</el-button>
      </template>
    </el-dialog>

    <!-- P0-2 登记风险等级 -->
    <el-dialog v-model="riskDialogVisible" title="登记订单风险等级" width="520px" :close-on-click-modal="false">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · 当前风险 {{ riskLevelText(detail?.riskLevel) }}
      </p>
      <el-form>
        <el-form-item label="目标风险等级">
          <el-select v-model="riskTarget">
            <el-option v-for="value in ERRAND_RISK_LEVEL_DOMAIN" :key="value" :value="value"
                       :label="riskLevelText(value)" />
          </el-select>
        </el-form-item>
        <el-form-item label="审批单 approvalId">
          <el-input v-model="riskApprovalId" placeholder="必须携带二次确认审批单（缺位服务端 409）" />
        </el-form-item>
        <el-form-item label="调整理由">
          <el-input v-model="riskReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="2~500 字，写入操作审计" />
        </el-form-item>
      </el-form>
      <p class="v2-errand__dialog-note">
        MEDIUM/HIGH/CRITICAL 会阻断自动完结；LOW 解除阻断。这也是申诉翻案后解除风险的唯一通道
        （翻案本身不改写风险等级）。
      </p>
      <template #footer>
        <el-button :disabled="submitting" @click="riskDialogVisible = false">取消</el-button>
        <el-button type="primary" :disabled="submitting" @click="confirmRisk">确认登记</el-button>
      </template>
    </el-dialog>

    <!-- P0-2 骑手违约回退（资金动作最重） -->
    <el-dialog v-model="defaultDialogVisible" title="判定骑手违约回退（资金动作）" width="520px" :close-on-click-modal="false">
      <p class="v2-errand__dialog-fact">
        {{ detail?.orderNo }} · 骑手 {{ detail?.riderId ?? '—' }} · {{ orderStateText(detail?.state) }}
      </p>
      <p class="v2-errand__dialog-note">
        订单将被判定过期、用户获得全额退款，并对骑手投递扣款命令。罚金由服务端履约策略派生，
        不由本页传入。仅限进行中订单。
      </p>
      <el-form>
        <el-form-item label="审批单 approvalId">
          <el-input v-model="defaultApprovalId" placeholder="必须携带二次确认审批单（缺位服务端 409）" />
        </el-form-item>
        <el-form-item label="判定理由">
          <el-input v-model="defaultReason" type="textarea" :rows="3" maxlength="500" show-word-limit
                    placeholder="2~500 字，写入操作审计" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="submitting" @click="defaultDialogVisible = false">取消</el-button>
        <el-button type="danger" :disabled="submitting" @click="confirmDefault">确认违约回退</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * V2 跑腿工作台：订单筛选列表 + 救援队列 + 单单处置抽屉 + 两个敏感动作。
 *
 * 服务端事实（出处 server-v2/feige-web/.../admin/V2AdminErrandController.java，读码核对）：
 *  - 五枚订单筛选参数（state/blockReason/riskLevel/disputeOpen/pendingConfirmation；完成方式与 state 一一对应，不设冗余筛选）
 *    全部被处理器读进 AdminListFilter，救援队列的 reason 同理 —— 所以本页只有服务端筛选，
 *    没有本地谓词，改条件必须重打服务端（useCursorList 的 server 模式）。
 *  - 救援队列行上恒有 blockReason != NONE；按 NONE 筛是一个必然空页，下拉不提供这个选项。
 *  - 重置收货码的 approvalId 在服务端是强制的（requireApprovalRef 缺位 409），契约把它标成可选
 *    只是"形状上收得下"；本页按必填校验，不让管理员白跑一次 409。
 *  - 收货码事实只有计数与锁定（attempts/maxAttempts/lockedUntil/resetCount），哈希/密文/明文
 *    在应用服务投影层就不存在 —— 界面明示"码值不可见"，不提供任何码值输入框。
 *  - 联系方式查看是敏感读：手机号只出现在那一次响应体；auditLogId 必须回显（"已审计"的证据），
 *    phone 缺席是事实（该方手机号缺失或策略隐藏），如实呈现不伪装成功。
 *  - 行与详情都**没有** serverTime：倒计时/队列年龄只能用浏览器时钟折算，页面顶部有声明。
 *
 * 状态机五态：两张列表各自由 useCursorList 提供 loading/empty/error/success/submitting；
 * 详情抽屉复用 loading/empty/error/success，动作期（activeAction 非空）即 submitting ——
 * 动作进行中按住抽屉与刷新控件，防止同一幂等键被点成两次。
 */
import { computed, onMounted, onUnmounted, ref, shallowRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  declareErrandRiderDefault,
  getAdminErrandOrder,
  getAdminUserErrandProfile,
  listAdminErrandOrders,
  listErrandRescueQueue,
  markErrandRisk,
  resetErrandReceiptCode,
  resolveErrandDispute,
  resolveErrandPostCompletionDispute,
  viewAdminErrandContact,
  type AdminErrandContactView,
  type AdminErrandOrderDetail,
  type AdminErrandOrderRow,
} from '../../api/admin'
import {
  ERRAND_BLOCK_REASON_DOMAIN,
  ERRAND_RISK_LEVEL_DOMAIN,
  ERRAND_STATE_DOMAIN,
  actionReceiptStateText,
  blockReasonTag,
  blockReasonText,
  closeKindText,
  completionMethodTag,
  completionMethodText,
  disputeStatusText,
  elapsedText,
  evidenceStageText,
  evidenceStatusTag,
  evidenceStatusText,
  errandItemTypeText,
  formatMoneyMinor,
  formatRfc3339,
  locationStatusTag,
  locationStatusText,
  orderStateTag,
  orderStateText,
  remainingText,
  riskLevelTag,
  riskLevelText,
} from '../shared/format'
import { describeActionFailure, describeLoadFailure } from '../shared/errors'
import { useCursorList, type CursorList } from '../shared/useCursorList'
import type { components } from '../../../../../../packages/api-contract/generated/typescript/schema'

type Schemas = components['schemas']
type ErrandState = Extract<Schemas['AdminOrderState'], Schemas['ErrandOrderState']>
type CompletionMethod = Schemas['ErrandCompletionMethod']
type BlockReason = Schemas['ErrandAutoCompletionBlockReason']
type RiskLevel = Schemas['ErrandRiskLevel']

/** 订单表筛选：六枚参数全部服务端消费，缺省一律 undefined（不发空串）。 */
interface OrderFilters {
  state?: ErrandState
  completionMethod?: CompletionMethod
  blockReason?: BlockReason
  riskLevel?: RiskLevel
  disputeOpen?: boolean
  pendingConfirmation?: boolean
}

const activeTab = ref<'orders' | 'rescue'>('orders')

const stateFilter = ref<'' | ErrandState>('')
const blockReasonFilter = ref<'' | BlockReason>('')
const riskLevelFilter = ref<'' | RiskLevel>('')
const disputeOpenOnly = ref(false)
const pendingConfirmationOnly = ref(false)

const orders = useCursorList<AdminErrandOrderRow, OrderFilters>({
  fetchPage: (query) => listAdminErrandOrders(query),
  filter: () => ({
    state: stateFilter.value === '' ? undefined : stateFilter.value,
    blockReason: blockReasonFilter.value === '' ? undefined : blockReasonFilter.value,
    riskLevel: riskLevelFilter.value === '' ? undefined : riskLevelFilter.value,
    disputeOpen: disputeOpenOnly.value || undefined,
    pendingConfirmation: pendingConfirmationOnly.value || undefined,
  }),
})

// 救援队列懒加载：切到该页签时才打第一枪，避免挂载即双请求。
const queueStarted = ref(false)
const queueReason = ref<'' | BlockReason>('')
const queue = useCursorList<AdminErrandOrderRow, { blockReason?: BlockReason }>({
  fetchPage: (query) => listErrandRescueQueue(query),
  filter: () => ({ blockReason: queueReason.value === '' ? undefined : queueReason.value }),
})

const queueReasonOptions = computed(() => ERRAND_BLOCK_REASON_DOMAIN.filter((value) => value !== 'NONE'))

const activeList = computed<CursorList<AdminErrandOrderRow>>(() => (activeTab.value === 'rescue' ? queue : orders))

/** 六枚筛选都进了 SQL ⇒ 改任何一枚都要重新打服务端（游标属于旧条件，本地续翻只会错页）。 */
watch([stateFilter, blockReasonFilter, riskLevelFilter, disputeOpenOnly, pendingConfirmationOnly],
  () => void orders.reload())
watch(queueReason, () => void queue.reload())
watch(activeTab, (tab) => {
  if (tab === 'rescue' && !queueStarted.value) {
    queueStarted.value = true
    void queue.reload()
  }
})

function refreshActive(): void {
  void activeList.value.reload()
}

function asRow(row: unknown): AdminErrandOrderRow {
  return row as AdminErrandOrderRow
}

// ---------------------------------------------------------------- 倒计时（浏览器时钟，仅参考）

/** 30 秒一跳只驱动重渲染；换算本身在 format.ts 的纯函数里。 */
const nowTick = ref(Date.now())
let ticker: ReturnType<typeof setInterval> | null = null
onMounted(() => {
  ticker = setInterval(() => { nowTick.value = Date.now() }, 30_000)
  void orders.reload()
})
onUnmounted(() => {
  if (ticker !== null) clearInterval(ticker)
})

// ---------------------------------------------------------------- 详情抽屉

type DetailPhase = 'idle' | 'loading' | 'empty' | 'error' | 'success'

const drawerVisible = ref(false)
const detailPhase = ref<DetailPhase>('idle')
const detailErrorText = ref('')
const detail = shallowRef<AdminErrandOrderDetail | null>(null)
const activeOrderId = ref('')
const activeAction = ref<null | 'reset' | 'contact' | 'dispute' | 'risk' | 'default'>(null)
const submitting = computed(() => activeAction.value !== null)

/** 证据按阶段分组（PICKUP/DELIVERY），组内保持服务端顺序。 */
const evidenceGroups = computed(() => {
  const items = detail.value?.evidence ?? []
  const groups: { stage: 'PICKUP' | 'DELIVERY'; items: Schemas['ErrandEvidenceItem'][] }[] = []
  for (const stage of ['PICKUP', 'DELIVERY'] as const) {
    const own = items.filter((item) => item.stage === stage)
    if (own.length > 0) groups.push({ stage, items: own })
  }
  return groups
})

function openDetail(row: AdminErrandOrderRow): void {
  activeOrderId.value = row.id
  contactResult.value = null
  drawerVisible.value = true
  void loadDetail(row.id)
}

function reopenDetail(): void {
  if (activeOrderId.value !== '') void loadDetail(activeOrderId.value)
}

async function loadDetail(orderId: string): Promise<void> {
  detailPhase.value = 'loading'
  detailErrorText.value = ''
  detail.value = null
  try {
    detail.value = await getAdminErrandOrder(orderId)
    detailPhase.value = 'success'
  } catch (cause) {
    detailErrorText.value = describeLoadFailure(cause)
    detailPhase.value = 'error'
  }
}

// ---------------------------------------------------------------- 敏感动作一：重置收货码

const resetDialogVisible = ref(false)
const resetApprovalId = ref('')
const resetReason = ref('')

function openReset(): void {
  resetApprovalId.value = ''
  resetReason.value = ''
  resetDialogVisible.value = true
}

/** 校验顺序即"先挡住必然 400/409 的那一类"：审批单 → 理由长度（进审计，与服务端下限同源）。 */
function prepareReset(): { ok: true; body: Schemas['AdminErrandReceiptResetRequest'] } | { ok: false; warning: string } {
  const approval = resetApprovalId.value.trim()
  if (approval === '') {
    return { ok: false as const, warning: '重置收货码必须携带审批单 approvalId（服务端缺位即 409，本页不发这种请求）' }
  }
  const text = resetReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: '重置理由至少 2 个字符（进操作审计）' }
  if (text.length > 500) return { ok: false as const, warning: '重置理由最长 500 个字符' }
  return { ok: true as const, body: { reason: text, approvalId: approval } }
}

async function confirmReset(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareReset()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('重置收货码',
    `确认重置订单 ${detail.value.orderNo} 的收货码？旧码立即作废，新码仅下单用户本人可见（管理端收不到码值）。`)
  if (!confirmed) return
  activeAction.value = 'reset'
  try {
    const receipt = await resetErrandReceiptCode(detail.value.id, prepared.body)
    resetDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// ---------------------------------------------------------------- 敏感动作二：查看联系方式

const contactDialogVisible = ref(false)
const contactParty = ref<'publisher' | 'rider'>('publisher')
const contactReason = ref('')
const contactApprovalId = ref('')
const contactResult = shallowRef<AdminErrandContactView | null>(null)

// ------------------------------------------------------------------ 用户档案（E09）
const profileVisible = ref(false)
const profileLoading = ref(false)
const profileError = ref('')
const profile = shallowRef<Schemas['AdminErrandUserProfile'] | null>(null)

async function openProfile(party: 'publisher' | 'rider'): Promise<void> {
  const order = detail.value
  if (!order) return
  const userId = party === 'rider' ? order.riderId : order.publisherId
  if (!userId) return
  // 理由模板化：服务端还会把它写进 ERRAND_PROFILE_VIEW 审计（2~200 字）
  const reason = `处置订单 ${order.orderNo} 时查看${party === 'rider' ? '骑手' : '发布者'}档案`
  profileVisible.value = true
  profileLoading.value = true
  profileError.value = ''
  profile.value = null
  try {
    profile.value = await getAdminUserErrandProfile(userId, { reason })
  } catch (error) {
    profileError.value = error instanceof Error ? error.message : String(error)
  } finally {
    profileLoading.value = false
  }
}

function openContact(): void {
  contactParty.value = 'publisher'
  contactReason.value = ''
  contactApprovalId.value = ''
  contactDialogVisible.value = true
}

function prepareContact(): { ok: true; body: Schemas['AdminErrandContactViewRequest'] } | { ok: false; warning: string } {
  const order = detail.value
  if (!order) return { ok: false as const, warning: '未选中订单' }
  const userId = contactParty.value === 'rider' ? order.riderId : order.publisherId
  if (!userId) return { ok: false as const, warning: '该订单没有骑手事实（未接单），只能查看发布者' }
  const text = contactReason.value.trim()
  if (text.length < 2) return { ok: false as const, warning: '查看理由至少 2 个字符（进操作审计）' }
  if (text.length > 200) return { ok: false as const, warning: '查看理由最长 200 个字符' }
  const approval = contactApprovalId.value.trim()
  const body: Schemas['AdminErrandContactViewRequest'] = { userId, reason: text }
  if (approval !== '') body.approvalId = approval
  return { ok: true as const, body }
}

async function confirmContact(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareContact()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('敏感查看联系方式',
    `确认查看订单 ${detail.value.orderNo} 参与方的联系方式？本次查看将写入操作审计（auditLogId 会回显）。`)
  if (!confirmed) return
  activeAction.value = 'contact'
  try {
    contactResult.value = await viewAdminErrandContact(detail.value.id, prepared.body)
    contactDialogVisible.value = false
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

/**
 * phone 缺席是事实不是失败：hidden=true 是策略拒绝，否则按"该方手机号事实缺失"呈现。
 * 两种情况审计都落了（auditLogId 在场），所以提示写"已审计"而不是"查看失败"。
 */
function contactResultText(view: AdminErrandContactView): string {
  if (view.phone === undefined) {
    return view.hidden ? '策略隐藏：服务端未下发号码' : '服务端未返回号码（该方手机号事实缺失）'
  }
  return view.phone
}

// ---------------------------------------------------------------- P0-2 裁决 / 风险 / 违约回退

/** 争议是否处于可裁决态：只有 OPEN 才放行按钮（否则服务端状态机必然拒绝）。 */
const disputeOpen = computed(() => detail.value?.dispute?.status === 'OPEN')

// 动作一：裁决争议（待确认期 / 售后期按 kind 分流到不同端点，共用一份表单）
const disputeDialogVisible = ref(false)
const disputeUpholdUser = ref(true)
const disputeNote = ref('')
const disputeApprovalId = ref('')
const disputeReason = ref('')

function openDispute(): void {
  disputeUpholdUser.value = true
  disputeNote.value = ''
  disputeApprovalId.value = ''
  disputeReason.value = ''
  disputeDialogVisible.value = true
}

function prepareDispute():
  | { ok: true; body: Schemas['ErrandDisputeResolveRequest']; postSale: boolean }
  | { ok: false; warning: string } {
  const order = detail.value
  if (!order) return { ok: false as const, warning: '未选中订单' }
  const approval = disputeApprovalId.value.trim()
  if (approval === '') {
    return { ok: false as const, warning: '裁决必须携带审批单 approvalId（服务端缺位即 409）' }
  }
  const note = disputeNote.value.trim()
  if (note.length < 2 || note.length > 500) return { ok: false as const, warning: '裁决结论需 2~500 字' }
  const reason = disputeReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '处置理由需 2~500 字' }
  return {
    ok: true as const,
    postSale: order.dispute?.kind === 'POST_SALE',
    body: { upholdUser: disputeUpholdUser.value, resolutionNote: note, approvalId: approval, reason },
  }
}

async function confirmDispute(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareDispute()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('裁决争议',
    `确认对订单 ${detail.value.orderNo} 作出裁决？竞态下并发裁决由服务端单胜（败方 409），结论与审批引用写入审计。`)
  if (!confirmed) return
  activeAction.value = 'dispute'
  try {
    const receipt = prepared.postSale
      ? await resolveErrandPostCompletionDispute(detail.value.id, prepared.body)
      : await resolveErrandDispute(detail.value.id, prepared.body)
    disputeDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// 动作二：登记风险等级
const riskDialogVisible = ref(false)
const riskTarget = ref<RiskLevel>('LOW')
const riskApprovalId = ref('')
const riskReason = ref('')

function openRisk(): void {
  riskTarget.value = (detail.value?.riskLevel as RiskLevel) ?? 'LOW'
  riskApprovalId.value = ''
  riskReason.value = ''
  riskDialogVisible.value = true
}

function prepareRisk():
  | { ok: true; body: Schemas['ErrandRiskMarkRequest'] }
  | { ok: false; warning: string } {
  if (!detail.value) return { ok: false as const, warning: '未选中订单' }
  const approval = riskApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '登记风险必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = riskReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '调整理由需 2~500 字' }
  return { ok: true as const, body: { risk: riskTarget.value, approvalId: approval, reason } }
}

async function confirmRisk(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareRisk()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('登记风险等级',
    `确认把订单 ${detail.value.orderNo} 的风险登记为「${riskLevelText(riskTarget.value)}」？中高风险将阻断自动完结。`)
  if (!confirmed) return
  activeAction.value = 'risk'
  try {
    const receipt = await markErrandRisk(detail.value.id, prepared.body)
    riskDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// 动作三：骑手违约回退
const defaultDialogVisible = ref(false)
const defaultApprovalId = ref('')
const defaultReason = ref('')

function openDefault(): void {
  defaultApprovalId.value = ''
  defaultReason.value = ''
  defaultDialogVisible.value = true
}

function prepareDefault():
  | { ok: true; body: Schemas['ErrandRiderDefaultRequest'] }
  | { ok: false; warning: string } {
  if (!detail.value) return { ok: false as const, warning: '未选中订单' }
  if (!detail.value.riderId) return { ok: false as const, warning: '该订单没有骑手事实（未接单），无法判定违约' }
  const approval = defaultApprovalId.value.trim()
  if (approval === '') return { ok: false as const, warning: '违约回退必须携带审批单 approvalId（服务端缺位即 409）' }
  const reason = defaultReason.value.trim()
  if (reason.length < 2 || reason.length > 500) return { ok: false as const, warning: '判定理由需 2~500 字' }
  return { ok: true as const, body: { approvalId: approval, reason } }
}

async function confirmDefault(): Promise<void> {
  if (!detail.value || submitting.value) return
  const prepared = prepareDefault()
  if (!prepared.ok) {
    ElMessage.warning(prepared.warning)
    return
  }
  const confirmed = await boxConfirm('骑手违约回退',
    `确认判定订单 ${detail.value.orderNo} 骑手违约？订单将过期、用户全额退款、并向骑手投递扣款命令。`)
  if (!confirmed) return
  activeAction.value = 'default'
  try {
    const receipt = await declareErrandRiderDefault(detail.value.id, prepared.body)
    defaultDialogVisible.value = false
    ElMessage.success(receiptText(receipt))
    await Promise.all([reloadDetailQuietly(), refreshActive()])
  } catch (cause) {
    ElMessage.error(describeActionFailure(cause))
  } finally {
    activeAction.value = null
  }
}

// ---------------------------------------------------------------- 回执与公共

/** NO_OP 是同键重放，必须显式说出来，不能读成"已执行"。 */
function receiptText(receipt: Schemas['AdminActionReceipt']): string {
  if (receipt.state === 'NO_OP') return '服务端判定无需变更（同键重放）'
  if (receipt.state === 'REJECTED') return `服务端拒绝：${receipt.message ?? receipt.state}`
  const audit = receipt.auditLogId ?? ''
  return `已受理（${actionReceiptStateText(receipt.state)}）；${audit === '' ? '审计日志 ID 未回填' : `审计 ${audit}`}`
}

async function boxConfirm(title: string, message: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, title, { type: 'warning', confirmButtonText: '确认', cancelButtonText: '取消' })
    return true
  } catch {
    return false
  }
}

/** 动作成功后详情就地重拉（计数/窗口都可能变了）；重拉失败只降级提示，不把抽屉打成错误页。 */
async function reloadDetailQuietly(): Promise<void> {
  try {
    detail.value = await getAdminErrandOrder(activeOrderId.value)
  } catch (cause) {
    ElMessage.warning(`详情刷新失败，收货码计数可能已过期：${describeLoadFailure(cause)}`)
  }
}

defineExpose({
  openProfile, profileVisible, profileLoading, profileError, profile,
  orders,
  queue,
  activeTab,
  activeList,
  nowTick,
  stateFilter,
  blockReasonFilter,
  riskLevelFilter,
  disputeOpenOnly,
  pendingConfirmationOnly,
  queueReason,
  queueReasonOptions,
  refreshActive,
  asRow,
  drawerVisible,
  detailPhase,
  detailErrorText,
  detail,
  activeOrderId,
  submitting,
  evidenceGroups,
  openDetail,
  reopenDetail,
  resetDialogVisible,
  resetApprovalId,
  resetReason,
  openReset,
  prepareReset,
  confirmReset,
  contactDialogVisible,
  contactParty,
  contactReason,
  contactApprovalId,
  contactResult,
  openContact,
  prepareContact,
  confirmContact,
  contactResultText,
  disputeOpen,
  disputeDialogVisible,
  disputeUpholdUser,
  disputeNote,
  disputeApprovalId,
  disputeReason,
  openDispute,
  prepareDispute,
  confirmDispute,
  riskDialogVisible,
  riskTarget,
  riskApprovalId,
  riskReason,
  openRisk,
  prepareRisk,
  confirmRisk,
  defaultDialogVisible,
  defaultApprovalId,
  defaultReason,
  openDefault,
  prepareDefault,
  confirmDefault,
  receiptText,
  remainingText,
  elapsedText,
})
</script>

<style scoped>
.v2-errand__bar {
  display: flex;
  align-items: center;
  gap: 12px;
}
.v2-errand__title {
  font-weight: 600;
}
.v2-errand__note {
  margin: 0 0 8px;
  color: #646a73;
  font-size: 12px;
}
.v2-errand__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 12px;
}
.v2-errand__state {
  width: 230px;
}
.v2-errand__reason {
  width: 190px;
}
.v2-errand__select {
  width: 170px;
}
.v2-errand__switch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: #646a73;
  font-size: 13px;
}
.v2-errand__phase {
  padding: 48px 0;
  text-align: center;
  color: #646a73;
}
.v2-errand__phase--error {
  color: #d03050;
}
.v2-errand__more {
  display: flex;
  justify-content: center;
  padding-top: 12px;
}
.v2-errand__section {
  margin: 16px 0 8px;
}
.v2-errand__evidence {
  margin-bottom: 8px;
}
.v2-errand__evidence-item {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
  padding: 6px 8px;
  background: #f5f7fa;
  border-radius: 4px;
  font-size: 12px;
  color: #303133;
}
.v2-errand__reject {
  color: #d03050;
}
.v2-errand__alert {
  margin-top: 12px;
}
.v2-errand__contact-phone {
  margin: 0;
  font-weight: 600;
}
.v2-errand__actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 16px;
}
.v2-errand__dialog-fact {
  margin: 0 0 12px;
  color: #646a73;
  font-size: 13px;
}
.v2-errand__dialog-note {
  margin: 8px 0 0;
  color: #a8abb2;
  font-size: 12px;
}
</style>
