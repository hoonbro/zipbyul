export function summarizeNormalSources(names: string[]): string {
  if (names.length === 0) return ''
  if (names.length <= 2) return `${names.join('·')}는 정상`
  return `외 ${names.length}개 소스는 정상`
}

const WEEKLY_SOURCE_CODES = new Set([
  'KAPT_BASIC',
  'REB_COMPLEX_IDENTITY',
  'REB_RONE_APT_INDEX',
])

export function sourceFreshnessThreshold(sourceCode: string): { delayHours: number; haltHours: number } {
  if (WEEKLY_SOURCE_CODES.has(sourceCode)) {
    return { delayHours: 8 * 24, haltHours: 15 * 24 }
  }
  if (sourceCode === 'ECOS') {
    return { delayHours: 30, haltHours: 54 }
  }
  return { delayHours: 15, haltHours: 27 }
}

export function sourceImpactText(sourceCode: string): string {
  switch (sourceCode) {
    case 'KAPT_BASIC':
      return '단지 세대수 정보 갱신'
    case 'REB_COMPLEX_IDENTITY':
      return '단지 식별 정보 갱신'
    case 'REB_RONE_APT_INDEX':
      return '월간 아파트 가격지수 갱신'
    default:
      return '새 감지 · 최신 정보 · 알림'
  }
}
