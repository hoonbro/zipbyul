import type { ReactNode } from 'react'

/** 필터·상세 공용 셸 — 앱 바텀시트(lg 미만)/웹 중앙 모달(lg 이상). */
export function SheetShell({ onClose, children }: { onClose: () => void; children: ReactNode }) {
  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/60 lg:items-center"
      onClick={onClose}
    >
      <div
        className="max-h-[90vh] w-full overflow-x-hidden overflow-y-auto rounded-t-card border-t border-line-float bg-surface px-5 pb-8 pt-3 [scrollbar-width:none] lg:max-w-[480px] lg:rounded-card lg:border lg:pb-6"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="mx-auto mb-4 h-1 w-10 rounded-full bg-line-float lg:hidden" />
        {children}
      </div>
    </div>
  )
}

export function FilterSection({ label, readout, right, children }: {
  label: string; readout?: string; right?: ReactNode; children: ReactNode
}) {
  return (
    <div>
      <div className="mb-2 flex items-center justify-between">
        <div className="flex items-baseline gap-2">
          <p className="text-xs font-bold text-muted">{label}</p>
          {readout && <span className="font-mono text-[13px] font-bold text-lime">{readout}</span>}
        </div>
        {right}
      </div>
      {children}
    </div>
  )
}
