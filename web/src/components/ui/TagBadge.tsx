import type { ReactNode } from 'react'
import { cx } from './cx'

interface TagBadgeProps {
  /** 본색 — 토큰 var() 사용 (예: 'var(--color-news-policy)') */
  color: string
  children: ReactNode
  className?: string
}

/** 태그/배지 — 배경 본색 14% 알파, 텍스트 본색, radius 6 (팔레트 규칙). */
export function TagBadge({ color, children, className }: TagBadgeProps) {
  return (
    <span
      className={cx('inline-flex items-center rounded-tag px-2 py-[3px] text-[11px] font-extrabold', className)}
      style={{ color, background: `color-mix(in srgb, ${color} 14%, transparent)` }}
    >
      {children}
    </span>
  )
}
