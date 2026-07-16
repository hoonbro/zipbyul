import { describe, expect, it } from 'vitest'
import { sourceFreshnessThreshold, summarizeNormalSources } from './statusBannerText'

describe('summarizeNormalSources', () => {
  it('omits the suffix when no other source is normal', () => {
    expect(summarizeNormalSources([])).toBe('')
  })

  it('keeps one normal source name visible', () => {
    expect(summarizeNormalSources(['한국은행 ECOS'])).toBe('한국은행 ECOS는 정상')
  })

  it('summarizes a long normal-source list by count', () => {
    expect(summarizeNormalSources(['A', 'B', 'C'])).toBe('외 3개 소스는 정상')
  })
})

describe('sourceFreshnessThreshold', () => {
  it('uses the daily ECOS schedule with grace time', () => {
    expect(sourceFreshnessThreshold('ECOS')).toEqual({ delayHours: 30, haltHours: 54 })
  })

  it('uses the twice-daily collector schedule for other API sources', () => {
    expect(sourceFreshnessThreshold('LH_NOTICE')).toEqual({ delayHours: 15, haltHours: 27 })
  })
})
