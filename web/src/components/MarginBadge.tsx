import { cx } from './ui'

const MARGIN_GRADES: Record<string, { label: string; cls: string }> = {
  HIGH: { label: '높음', cls: 'border-up/30 bg-up/10 text-up' },
  MID: { label: '보통', cls: 'border-warn/30 bg-warn/10 text-warn' },
  LOW: { label: '낮음', cls: 'border-down/30 bg-down/10 text-down' },
  UNAVAILABLE: { label: '표본 부족', cls: 'border-transparent bg-line text-faint' },
}

interface MarginBadgeProps {
  grade: string | null | undefined
  /** grade가 null일 때 표기 (예: 임대형) — 없으면 '—' 텍스트만 */
  fallbackLabel?: string
  className?: string
}

/** 안전마진 등급 배지 — 높음 up / 보통 warn / 낮음 down / 표본부족·임대형 faint. */
export function MarginBadge({ grade, fallbackLabel, className }: MarginBadgeProps) {
  const g = grade ? MARGIN_GRADES[grade] : undefined
  if (!g && !fallbackLabel) {
    return <span className={cx('text-xs font-bold text-faint', className)}>—</span>
  }
  return (
    <span
      className={cx(
        'inline-flex items-center rounded-lg border px-2.5 py-1 text-xs font-extrabold',
        g ? g.cls : 'border-transparent bg-line text-faint',
        className,
      )}
    >
      {g ? g.label : fallbackLabel}
    </span>
  )
}
