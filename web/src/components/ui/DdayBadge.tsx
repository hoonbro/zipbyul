import { cx } from './cx'

interface DdayBadgeProps {
  /** D-day 잔여 일수. 0=오늘, 음수=지남 */
  d: number
  className?: string
}

/** D-day — Mono 13/800 컬러 텍스트(배경 없음). 임박(D-3 이내)=warn, 여유=lime, 지남=track. */
export function DdayBadge({ d, className }: DdayBadgeProps) {
  const text = d === 0 ? '오늘' : d > 0 ? `D-${d}` : `D+${-d}`
  return (
    <span
      className={cx(
        'inline-flex items-center font-mono text-[13px] font-extrabold',
        d < 0 ? 'text-track' : d <= 3 ? 'text-warn' : 'text-lime',
        className,
      )}
    >
      {text}
    </span>
  )
}
