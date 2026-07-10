import { WifiOff } from 'lucide-react'
import { cx } from './cx'

interface OfflineBannerProps {
  /** 마지막 성공 응답 시각 표기 (예: '오늘 07:40') */
  lastUpdatedText?: string
  className?: string
}

/** X3 오프라인 지속 배너 — warn 틴트, 콘텐츠 상단, 수집 지연 배너보다 우선(§3.6). */
export function OfflineBanner({ lastUpdatedText, className }: OfflineBannerProps) {
  return (
    <div
      role="status"
      className={cx(
        'flex items-center gap-2.5 rounded-inner border border-warn/30 bg-warn/7 px-3.5 py-2.5',
        className,
      )}
    >
      <WifiOff size={15} strokeWidth={1.8} className="shrink-0 text-warn" />
      <span className="flex-1 text-xs font-bold text-warn">
        오프라인{lastUpdatedText ? ` · ${lastUpdatedText} 기준 데이터를 보는 중` : ' · 연결되면 자동으로 새로고침돼요'}
      </span>
      <span
        aria-hidden
        className="h-3.5 w-3.5 shrink-0 animate-spin rounded-full border-2 border-warn/30 border-t-warn"
      />
    </div>
  )
}
