export function summarizeNormalSources(names: string[]): string {
  if (names.length === 0) return ''
  if (names.length <= 2) return `${names.join('·')}는 정상`
  return `외 ${names.length}개 소스는 정상`
}

export function sourceFreshnessThreshold(sourceCode: string): { delayHours: number; haltHours: number } {
  return sourceCode === 'ECOS'
    ? { delayHours: 30, haltHours: 54 }
    : { delayHours: 15, haltHours: 27 }
}
