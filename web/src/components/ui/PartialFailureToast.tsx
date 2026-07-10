import { AlertTriangle } from 'lucide-react'
import { cx } from './cx'

interface PartialFailureToastProps {
  message?: string
  onRetry: () => void
  className?: string
}

/** X4 부분 실패 플로팅 토스트 — 화면 유지, 실패한 데이터만 재시도. */
export function PartialFailureToast({ message = '일부 데이터를 불러오지 못했어요', onRetry, className }: PartialFailureToastProps) {
  return (
    <div
      role="alert"
      className={cx(
        'fixed inset-x-[18px] bottom-[calc(64px+env(safe-area-inset-bottom)+14px)] z-50 flex items-center gap-2.5 rounded-[14px] border border-down/30 bg-surface-3 px-4 py-3 shadow-[0_12px_40px_rgba(0,0,0,0.5)]',
        'lg:inset-x-auto lg:right-8 lg:bottom-8 lg:w-[380px]',
        className,
      )}
    >
      <AlertTriangle size={16} strokeWidth={1.8} className="shrink-0 text-down" />
      <span className="flex-1 text-xs font-bold text-ink">{message}</span>
      <button type="button" onClick={onRetry} className="shrink-0 text-xs font-extrabold text-lime">
        재시도
      </button>
    </div>
  )
}
