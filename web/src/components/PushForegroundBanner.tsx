import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { ArrowRight } from 'lucide-react'
import { onForegroundMessage } from '../lib/firebase'

interface Toast {
  category: string
  title: string
  link: string | null
}

const DURATION = 5000
const DEBUG_EVENT = 'zipbyul:foreground-message'

/**
 * T2 포그라운드 알림 배너 — 앱 사용 중 FCM 수신 시 상단에 5초 표시.
 * 뱃지=notification.title(카테고리) / 본문=notification.body / 탭 시 data.link 딥링크(없으면 알림함).
 * 이전 배너는 백엔드에서 IN_APP 알림함에 이미 적재되므로 최신 1개만 표시한다.
 */
export default function PushForegroundBanner() {
  const [toast, setToast] = useState<Toast | null>(null)
  const navigate = useNavigate()
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)

  useEffect(() => {
    let unsub = () => {}
    const show = (next: Toast) => {
      setToast(next)
      clearTimeout(timer.current)
      timer.current = setTimeout(() => setToast(null), DURATION)
    }
    onForegroundMessage((payload) => {
      const n = payload.notification
      show({
        category: n?.title ?? '집별 알림',
        title: n?.body ?? '',
        link: payload.data?.link ?? null,
      })
    }).then((fn) => {
      unsub = fn
    })

    const debugHandler = (event: Event) => {
      const detail = (event as CustomEvent<Partial<Toast>>).detail ?? {}
      show({
        category: detail.category ?? '집별 알림',
        title: detail.title ?? '테스트 알림입니다',
        link: detail.link ?? '/notifications',
      })
    }
    if (import.meta.env.DEV) {
      window.addEventListener(DEBUG_EVENT, debugHandler)
      const params = new URLSearchParams(window.location.search)
      if (params.get('t2') === '1') {
        show({
          category: params.get('t2Category') ?? '청약 알림',
          title: params.get('t2Title') ?? '마포 행복주택 3차, 내일 18:00 마감',
          link: params.get('t2Link') ?? '/notifications',
        })
      }
    }

    return () => {
      unsub()
      if (import.meta.env.DEV) {
        window.removeEventListener(DEBUG_EVENT, debugHandler)
      }
      clearTimeout(timer.current)
    }
  }, [])

  if (!toast) {
    return null
  }

  const go = () => {
    setToast(null)
    navigate(toast.link ?? '/notifications')
  }

  return (
    <div className="animate-fade fixed inset-x-3 top-[calc(env(safe-area-inset-top)_+_8px)] z-50 mx-auto max-w-[420px] overflow-hidden rounded-[22px] border border-line-float bg-float/95 shadow-[0_24px_60px_rgba(0,0,0,0.65)] backdrop-blur">
      {/* 진행률 바 — 5초 소멸 카운트다운 */}
      <div key={toast.title} className="h-[3px] w-full bg-line">
        <div className="zb-banner-progress h-full bg-lime" />
      </div>
      <button
        type="button"
        aria-label="포그라운드 알림"
        onClick={go}
        className="flex w-full items-start gap-3 px-4 pb-3 pt-3.5 text-left"
      >
        <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-[13px] bg-lime text-[18px] font-extrabold text-on-lime">
          집
        </span>
        <span className="min-w-0 flex-1">
          <span className="flex items-center gap-2">
            <span className="font-mono text-[10px] font-bold uppercase tracking-wider text-lime">{toast.category}</span>
            <span className="text-[10px] text-ghost">지금</span>
          </span>
          {toast.title && (
            <span className="mt-1 line-clamp-2 block text-sm font-extrabold leading-snug text-ink">{toast.title}</span>
          )}
        </span>
        <span className="flex h-[30px] w-[30px] shrink-0 items-center justify-center rounded-full border border-lime/30 bg-lime/12 text-lime">
          <ArrowRight size={14} strokeWidth={2.4} />
        </span>
      </button>
    </div>
  )
}
