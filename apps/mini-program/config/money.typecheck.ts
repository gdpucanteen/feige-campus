import type { components } from '../../../packages/api-contract/generated/typescript/schema'
import type { listWithdrawals } from '../src/v2/services/api/money'

type Equal<A, B> = (<T>() => T extends A ? 1 : 2) extends <T>() => T extends B ? 1 : 2 ? true : false
type Assert<T extends true> = T

type _WithdrawalFilterMatchesContract = Assert<Equal<
  NonNullable<NonNullable<Parameters<typeof listWithdrawals>[0]>['status']>,
  components['schemas']['WithdrawalStatus']
>>
