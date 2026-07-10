import type { RecentTransaction } from './types'

const eok = (manwon: number): string => {
  const v = manwon / 10000
  return `${Number.isInteger(v) ? v : v.toFixed(1)}억`
}

/** 직전 거래 대비 표기 (W1/W5/M6 「직전 +0.5억」·「보합」) */
export function deltaLabel(t: Pick<RecentTransaction, 'priceManwon' | 'prevPriceManwon'>): {
  text: string
  cls: string
} | null {
  if (t.priceManwon == null || t.prevPriceManwon == null) return null
  const diff = t.priceManwon - t.prevPriceManwon
  if (diff === 0) return { text: '보합', cls: 'text-faint' }
  const abs = Math.abs(diff)
  const amount = abs >= 10000 ? eok(abs) : `${abs.toLocaleString()}만`
  return diff > 0
    ? { text: `직전 +${amount}`, cls: 'text-up' }
    : { text: `직전 -${amount}`, cls: 'text-down' }
}
