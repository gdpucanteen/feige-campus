import { defineComponent, h, type PropType } from 'vue'
import { useI18n } from 'vue-i18n'
import type { components } from '@api-schema'
import { formatMoneyMinor } from '../shared/format'

type Commitment = components['schemas']['AdminErrandActionPreview']

const impactKind = {
  WALLET_REFUND: 'admin.v2.approvals.impactKind.WALLET_REFUND',
  RIDER_EARNING: 'admin.v2.approvals.impactKind.RIDER_EARNING',
  RIDER_COMPENSATION: 'admin.v2.approvals.impactKind.RIDER_COMPENSATION',
  RIDER_DEBIT: 'admin.v2.approvals.impactKind.RIDER_DEBIT',
}

const impactParty = {
  ESCROW: 'admin.v2.approvals.impactParty.ESCROW',
  ORIGINAL_PAYER: 'admin.v2.approvals.impactParty.ORIGINAL_PAYER',
  RIDER_SETTLEMENT_ACCOUNT: 'admin.v2.approvals.impactParty.RIDER_SETTLEMENT_ACCOUNT',
}

const impactDisposition = {
  FIRST_SUBMISSION: 'admin.v2.approvals.impactDisposition.FIRST_SUBMISSION',
  REGISTERED_NO_NEW: 'admin.v2.approvals.impactDisposition.REGISTERED_NO_NEW',
  RETRY_ORIGINAL_KEY: 'admin.v2.approvals.impactDisposition.RETRY_ORIGINAL_KEY',
  UNCONFIRMED: 'admin.v2.approvals.impactDisposition.UNCONFIRMED',
  NO_NEW_EFFECT: 'admin.v2.approvals.impactDisposition.NO_NEW_EFFECT',
}

export const ApprovalImpact = defineComponent({
  name: 'ApprovalImpact',
  props: {
    commitment: Object as PropType<Commitment | null>,
    actionLabel: { type: Function as PropType<(action: string) => string>, required: true },
    title: String,
  },
  setup(props) {
    const { t } = useI18n()
    const field = (label: string, value: string | number) =>
      h('div', [h('dt', t(label)), h('dd', { style: { overflowWrap: 'anywhere' } }, String(value))])
    return () => {
      const commitment = props.commitment
      if (!commitment) return h('p', t('admin.v2.approvals.commitmentMissing'))
      return h('section', { 'data-testid': 'approval-frozen-impact' }, [
        h('h4', props.title ?? t('admin.v2.approvals.commitmentTitle')),
        h('dl', [
          field('admin.v2.approvals.commitmentVersion', commitment.orderVersion),
          field('admin.v2.approvals.commitmentDecision', props.actionLabel(commitment.action)),
        ]),
        commitment.impacts.length === 0
          ? h('p', t('admin.v2.approvals.commitmentNoImpact'))
          : h('ul', commitment.impacts.map((impact) => h('li', [
            h('strong', t(impactKind[impact.kind])),
            h('dl', [
              field('admin.v2.approvals.commitmentAmount', impact.amount
                ? formatMoneyMinor(impact.amount.minor, impact.amount.currency) : '—'),
              field('admin.v2.approvals.commitmentSource', [
                impact.from ? t(impactParty[impact.from]) : '',
                impact.kind === 'RIDER_DEBIT' ? impact.subjectId : null,
              ].filter(Boolean).join(' · ') || '—'),
              field('admin.v2.approvals.commitmentBeneficiary', [
                impact.to ? t(impactParty[impact.to]) : '',
                impact.kind === 'RIDER_DEBIT' ? null : impact.subjectId,
              ].filter(Boolean).join(' · ') || '—'),
              field('admin.v2.approvals.commitmentEvent', impact.eventId ?? '—'),
              field('admin.v2.approvals.commitmentDisposition', t(impactDisposition[impact.disposition])),
              ...(impact.posted ? [field('admin.v2.approvals.commitmentPosted',
                formatMoneyMinor(impact.posted.minor, impact.posted.currency))] : []),
            ]),
          ]))),
      ])
    }
  },
})
