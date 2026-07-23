import { describe, expect, it } from 'vitest'
import {
  sourceFreshnessThreshold,
  sourceImpactText,
  summarizeNormalSources,
} from './statusBannerText'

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

  it('does not flag weekly collectors after the generic 27-hour window', () => {
    expect(sourceFreshnessThreshold('KAPT_BASIC')).toEqual({
      delayHours: 8 * 24,
      haltHours: 15 * 24,
    })
    expect(sourceFreshnessThreshold('REB_COMPLEX_IDENTITY')).toEqual({
      delayHours: 8 * 24,
      haltHours: 15 * 24,
    })
  })

  it('uses the twice-daily collector schedule for other API sources', () => {
    expect(sourceFreshnessThreshold('LH_NOTICE')).toEqual({ delayHours: 15, haltHours: 27 })
  })
})

describe('sourceImpactText', () => {
  it('limits KAPT impact to household-count metadata', () => {
    expect(sourceImpactText('KAPT_BASIC')).toBe('단지 세대수 정보 갱신')
  })

  it('keeps the general impact for feed sources', () => {
    expect(sourceImpactText('LH_NOTICE')).toBe('새 감지 · 최신 정보 · 알림')
  })
})
