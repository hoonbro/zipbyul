import { useState } from 'react'
import { RefreshCw } from 'lucide-react'

interface PwaUpdateNoticeProps {
  needRefresh: boolean
  onApply: () => Promise<void>
  onDismiss: () => void
}

export default function PwaUpdateNotice({ needRefresh, onApply, onDismiss }: PwaUpdateNoticeProps) {
  const [applying, setApplying] = useState(false)
  const [failed, setFailed] = useState(false)

  if (!needRefresh) return null

  const applyUpdate = async () => {
    setApplying(true)
    setFailed(false)
    try {
      await onApply()
      onDismiss()
    } catch {
      setApplying(false)
      setFailed(true)
    }
  }

  return (
    <div
      role="status"
      className="animate-fade fixed inset-x-[18px] bottom-[calc(66px+min(env(safe-area-inset-bottom),16px))] z-[60] mx-auto flex max-w-[440px] items-center gap-3 rounded-[14px] border border-lime/30 bg-float/95 px-4 py-3 shadow-[0_16px_48px_rgba(0,0,0,0.55)] backdrop-blur lg:inset-x-auto lg:right-8 lg:bottom-8 lg:w-[410px]"
    >
      <span className="flex size-9 shrink-0 items-center justify-center rounded-full bg-lime/12 text-lime">
        <RefreshCw size={17} strokeWidth={2.2} className={applying ? 'animate-spin' : ''} />
      </span>
      <span className="min-w-0 flex-1">
        <span className="block text-sm font-extrabold text-ink">새 버전이 준비됐어요</span>
        <span className={`mt-0.5 block text-xs ${failed ? 'text-down' : 'text-muted'}`}>
          {failed ? '적용하지 못했어요. 다시 시도해 주세요.' : '지금 적용하면 최신 화면으로 다시 열립니다.'}
        </span>
      </span>
      <span className="flex shrink-0 flex-col items-end gap-1">
        <button
          type="button"
          disabled={applying}
          onClick={applyUpdate}
          className="min-h-9 rounded-btn bg-lime px-3 text-xs font-extrabold text-on-lime disabled:opacity-60"
        >
          {applying ? '적용 중…' : failed ? '다시 적용' : '새 버전 적용'}
        </button>
        {!applying && (
          <button type="button" onClick={onDismiss} className="min-h-7 px-1 text-[11px] font-bold text-muted">
            나중에
          </button>
        )}
      </span>
    </div>
  )
}
