import type { ReactNode } from 'react'
import { cx } from './cx'
import { Button } from './Button'
import { IconBox } from './IconBox'

interface ErrorStateProps {
  icon: ReactNode
  title: string
  description?: string
  /** ERR 코드 — Mono 표기 (예: 'ERR 500') */
  code?: string
  onRetry?: () => void
  retryLabel?: string
  className?: string
}

export function ErrorState({ icon, title, description, code, onRetry, retryLabel = '다시 시도', className }: ErrorStateProps) {
  return (
    <div className={cx('flex flex-col items-center gap-3 py-12 text-center', className)}>
      <IconBox size={48} tone="error">
        {icon}
      </IconBox>
      <div className="flex flex-col gap-1">
        <p className="text-sm font-bold text-ink">{title}</p>
        {description && <p className="text-xs text-muted">{description}</p>}
        {code && <p className="font-mono text-[11px] font-medium text-faint">{code}</p>}
      </div>
      {onRetry && (
        <Button variant="secondary" onClick={onRetry} className="mt-1">
          {retryLabel}
        </Button>
      )}
    </div>
  )
}
