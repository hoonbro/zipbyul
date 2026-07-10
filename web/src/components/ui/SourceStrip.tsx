import { cx } from './cx'

export interface SourceStripItem {
  name: string
  grade: string
  available: boolean
}

/** W1 푸터 소스 스트립 — GET /v1/source-status 응답 표시 (데이터 연결은 Phase B). */
export function SourceStrip({ items, className }: { items: SourceStripItem[]; className?: string }) {
  return (
    <div className={cx('flex flex-wrap items-center gap-x-3 gap-y-1 text-[11px] text-faint', className)}>
      {items.map((s) => (
        <span key={s.name} className="inline-flex items-center gap-1">
          <span
            aria-hidden
            className={cx('h-1 w-1 rounded-full', s.available ? 'bg-live' : 'bg-down')}
          />
          {s.name} <span className="font-mono font-medium">{s.grade}</span>
        </span>
      ))}
    </div>
  )
}
