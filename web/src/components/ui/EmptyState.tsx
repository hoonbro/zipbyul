import type { ReactNode } from 'react'
import { cx } from './cx'
import { IconBox } from './IconBox'

interface EmptyStateProps {
  icon: ReactNode
  title: string
  description?: string
  /** 조건 완화/알림 CTA — 막다른 화면 금지 (팔레트 §14) */
  action?: ReactNode
  className?: string
}

export function EmptyState({ icon, title, description, action, className }: EmptyStateProps) {
  return (
    <div className={cx('flex flex-col items-center gap-3 py-12 text-center', className)}>
      <IconBox size={64}>{icon}</IconBox>
      <div className="flex flex-col gap-1">
        <p className="text-sm font-bold text-ink">{title}</p>
        {description && <p className="text-xs text-muted">{description}</p>}
      </div>
      {action && <div className="mt-1 flex items-center gap-2">{action}</div>}
    </div>
  )
}
