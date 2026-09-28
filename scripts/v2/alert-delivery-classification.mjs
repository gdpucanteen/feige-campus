/**
 * Keep local Alertmanager routing checks separate from real notification proof.
 * A local sink is useful for config/regression coverage, but it is not evidence
 * that an IM/SMS/email provider accepted the notification.
 */
export function classifyAlertDeliveryExit({ assertionsPassed, externalVerified }) {
  if (!assertionsPassed) return 1
  return externalVerified ? 0 : 2
}
