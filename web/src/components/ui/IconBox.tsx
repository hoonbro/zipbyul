import type { ReactNode } from 'react'
import { cx } from './cx'

interface IconBoxProps {
  /** 컨테이너 규격 (팔레트 §09): 32 리스트행 · 48 시맨틱 강조 · 64 빈 상태 */
  size?: 32 | 48 | 64
  tone?: 'neutral' | 'error' | 'warn' | 'lime'
  children: ReactNode
  className?: string
}

const SIZE = {
  32: 'h-8 w-8 rounded-btn [&>svg]:h-[15px] [&>svg]:w-[15px]',
  48: 'h-12 w-12 rounded-[14px] [&>svg]:h-5 [&>svg]:w-5',
  64: 'h-16 w-16 rounded-[20px] [&>svg]:h-[26px] [&>svg]:w-[26px]',
} as const

export function IconBox({ size = 32, tone = 'neutral', children, className }: IconBoxProps) {
  const toneCls =
    tone === 'error'
      ? 'border border-down/25 bg-down/7 text-down'
      : tone === 'warn'
        ? 'border border-warn/25 bg-warn/7 text-warn'
        : tone === 'lime'
          ? 'bg-lime-tint text-lime'
          : size === 64
            ? 'border border-white/8 bg-surface-2 text-ghost'
            : 'bg-surface-2 text-muted'
  return (
    <span className={cx('inline-flex shrink-0 items-center justify-center', SIZE[size], toneCls, className)}>
      {children}
    </span>
  )
}
