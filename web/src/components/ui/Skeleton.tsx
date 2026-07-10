import { cx } from './cx'

/** 스켈레톤 — 실제 레이아웃 골격 그대로 배치하고 zb-shimmer 1.6s (팔레트 §14). */
export function Skeleton({ className }: { className?: string }) {
  return (
    <div
      aria-hidden
      className={cx(
        'animate-shimmer rounded-inner bg-[linear-gradient(90deg,var(--color-skeleton)_25%,var(--color-skeleton-hi)_50%,var(--color-skeleton)_75%)] bg-[length:200%_100%]',
        className,
      )}
    />
  )
}
