import type { RecentTransaction } from './types'

const eok = (manwon: number): string => {
  const v = manwon / 10000
  return `${Number.isInteger(v) ? v : v.toFixed(1)}억`
}

const amountLabel = (manwon: number): string =>
  manwon >= 10000 ? eok(manwon) : `${manwon.toLocaleString()}만`

/** 직전 거래 표기. 월세는 보증금 변동만 단독 표기하지 않고 이전 보증금/월세 쌍을 보여준다. */
export function deltaLabel(t: Pick<RecentTransaction,
  'tradeType' | 'priceManwon' | 'monthlyRentManwon' | 'prevPriceManwon' | 'prevMonthlyRentManwon'
>): {
  text: string
  cls: string
} | null {
  if (t.tradeType === 'MONTHLY') {
    if (t.prevPriceManwon == null || t.prevMonthlyRentManwon == null) return null
    return {
      text: `직전 ${amountLabel(t.prevPriceManwon)} / ${t.prevMonthlyRentManwon.toLocaleString()}만`,
      cls: 'text-faint',
    }
  }
  if (t.priceManwon == null || t.prevPriceManwon == null) return null
  const diff = t.priceManwon - t.prevPriceManwon
  if (diff === 0) return { text: '보합', cls: 'text-faint' }
  const abs = Math.abs(diff)
  const amount = amountLabel(abs)
  return diff > 0
    ? { text: `직전 +${amount}`, cls: 'text-up' }
    : { text: `직전 -${amount}`, cls: 'text-down' }
}
