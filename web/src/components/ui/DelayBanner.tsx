import { AlertTriangle, Clock } from 'lucide-react'
import { cx } from './cx'

interface DelayBannerProps {
  /** warn = 수집 지연 · danger = 수집 중단(12시간 이상) */
  severity?: 'warn' | 'danger'
  title: string
  description?: string
  actionLabel?: string
  onAction?: () => void
  className?: string
}

/** X2 수집 지연/중단 배너 — 화면 상단 비차단. 여러 소스 장애 시 심각도 높은 1개만(§3.6). */
export function DelayBanner({ severity = 'warn', title, description, actionLabel, onAction, className }: DelayBannerProps) {
  const danger = severity === 'danger'
  const Icon = danger ? AlertTriangle : Clock
  return (
    <div
      role="status"
      className={cx(
        'flex items-center gap-3 rounded-inner border px-3.5 py-2.5',
        danger ? 'border-down/28 bg-down/5' : 'border-warn/30 bg-warn/6',
        className,
      )}
    >
      <Icon size={16} strokeWidth={1.8} className={cx('shrink-0', danger ? 'text-down' : 'text-warn')} />
      <div className="min-w-0 flex-1">
        <p className={cx('text-[13px] font-extrabold', danger ? 'text-down' : 'text-warn')}>{title}</p>
        {description && <p className="mt-0.5 text-xs text-muted">{description}</p>}
      </div>
      {actionLabel && onAction && (
        <button
          type="button"
          onClick={onAction}
          className={cx(
            'flex min-h-11 shrink-0 items-center rounded-btn px-2 text-xs font-bold lg:min-h-0 lg:px-0',
            danger ? 'text-down' : 'text-warn',
          )}
        >
          {actionLabel}
        </button>
      )}
    </div>
  )
}
