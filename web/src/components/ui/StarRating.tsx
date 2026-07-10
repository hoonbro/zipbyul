import { cx } from './cx'

interface StarRatingProps {
  value: number
  /** 중요도 별점 최대 (디자인 기본 4) */
  max?: number
  className?: string
}

export function StarRating({ value, max = 4, className }: StarRatingProps) {
  const filled = Math.max(0, Math.min(value, max))
  return (
    <span
      className={cx('font-mono text-[11px] font-bold', className)}
      role="img"
      aria-label={`중요도 ${filled}/${max}`}
    >
      <span className="text-news-policy">{'★'.repeat(filled)}</span>
      <span className="text-track">{'★'.repeat(max - filled)}</span>
    </span>
  )
}
