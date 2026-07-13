import { useEffect, useRef, type PointerEvent, type ReactNode } from 'react'

const DISMISS_DISTANCE = 80
const DISMISS_VELOCITY = 0.6
const DISMISS_DURATION = 200

interface DragState {
  pointerId: number
  startY: number
  startedAt: number
  distance: number
}

/** 필터·상세 공용 셸 — 앱 바텀시트(lg 미만)/웹 중앙 모달(lg 이상). */
export function SheetShell({ onClose, children }: { onClose: () => void; children: ReactNode }) {
  const sheetRef = useRef<HTMLDivElement>(null)
  const drag = useRef<DragState | null>(null)
  const closeTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)

  useEffect(() => () => clearTimeout(closeTimer.current), [])

  const moveSheet = (distance: number, dragging: boolean) => {
    const sheet = sheetRef.current
    if (!sheet) return
    sheet.style.transition = dragging ? 'none' : ''
    sheet.style.transform = distance > 0 ? `translate3d(0, ${distance}px, 0)` : ''
  }

  const resetSheet = () => {
    drag.current = null
    moveSheet(0, false)
  }

  const dismissSheet = () => {
    drag.current = null
    const sheet = sheetRef.current
    if (!sheet) return onClose()
    sheet.style.transition = ''
    sheet.style.transform = 'translate3d(0, 100vh, 0)'
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches
    closeTimer.current = setTimeout(onClose, reduced ? 0 : DISMISS_DURATION)
  }

  const handlePointerDown = (event: PointerEvent<HTMLDivElement>) => {
    event.currentTarget.setPointerCapture?.(event.pointerId)
    drag.current = {
      pointerId: event.pointerId,
      startY: event.clientY,
      startedAt: performance.now(),
      distance: 0,
    }
    moveSheet(0, true)
  }

  const handlePointerMove = (event: PointerEvent<HTMLDivElement>) => {
    const current = drag.current
    if (!current || current.pointerId !== event.pointerId) return
    event.preventDefault()
    current.distance = Math.max(0, event.clientY - current.startY)
    moveSheet(current.distance, true)
  }

  const handlePointerUp = (event: PointerEvent<HTMLDivElement>) => {
    const current = drag.current
    if (!current || current.pointerId !== event.pointerId) return
    const elapsed = Math.max(1, performance.now() - current.startedAt)
    const velocity = current.distance / elapsed
    if (current.distance >= DISMISS_DISTANCE || (current.distance >= 24 && velocity >= DISMISS_VELOCITY)) {
      dismissSheet()
    } else {
      resetSheet()
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/60 lg:items-center"
      onClick={onClose}
    >
      <div
        ref={sheetRef}
        className="flex max-h-[calc(100dvh-env(safe-area-inset-top)-8px)] w-full flex-col overflow-hidden rounded-t-card border-t border-line-float bg-surface transition-transform duration-200 ease-out motion-reduce:transition-none lg:max-h-[90vh] lg:max-w-[480px] lg:rounded-card lg:border"
        onClick={(e) => e.stopPropagation()}
        onPointerMove={handlePointerMove}
        onPointerUp={handlePointerUp}
        onPointerCancel={resetSheet}
      >
        <div
          data-sheet-drag-handle
          className="flex h-11 shrink-0 touch-none cursor-grab items-start justify-center bg-surface pt-3 active:cursor-grabbing lg:hidden"
          onPointerDown={handlePointerDown}
        >
          <span className="h-1 w-10 rounded-full bg-line-float" />
        </div>
        <div className="min-h-0 overflow-x-hidden overflow-y-auto px-5 pb-[calc(2rem+env(safe-area-inset-bottom))] pt-2 [scrollbar-width:none] lg:pb-6 lg:pt-3">
          {children}
        </div>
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
