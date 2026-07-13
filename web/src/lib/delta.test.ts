import { describe, expect, it } from 'vitest'
import { deltaLabel } from './delta'

describe('deltaLabel', () => {
  it('shows the previous deposit and rent pair for monthly transactions', () => {
    expect(deltaLabel({
      tradeType: 'MONTHLY',
      priceManwon: 1000,
      monthlyRentManwon: 83,
      prevPriceManwon: 18000,
      prevMonthlyRentManwon: 30,
    })).toEqual({ text: '직전 1.8억 / 30만', cls: 'text-faint' })
  })

  it('keeps the price delta for non-monthly transactions', () => {
    expect(deltaLabel({
      tradeType: 'JEONSE',
      priceManwon: 29000,
      monthlyRentManwon: null,
      prevPriceManwon: 40000,
      prevMonthlyRentManwon: null,
    })).toEqual({ text: '직전 -1.1억', cls: 'text-down' })
  })
})
