import { BellOff, Inbox } from 'lucide-react'
import { Link, useNavigate } from 'react-router-dom'
import { useNotifications } from '../lib/hooks'
import { Button, EmptyState, ErrorState, Skeleton, TagBadge } from '../components/ui'
import { apiFetch } from '../lib/api'
import type { NotificationLogItem } from '../lib/types'

const CHANNEL_LABEL: Record<string, string> = { PUSH: '푸시', IN_APP: '앱내', DIGEST: '요약' }

/** 알림을 전송 채널이 아니라 사용자 관점 유형(무슨 일인지)으로 분류. refType·link 기반. */
function notificationKind(n: NotificationLogItem): { label: string; color: string } {
  if (n.channel === 'DIGEST') return { label: '하루 요약', color: 'var(--color-muted)' }
  const link = n.link ?? ''
  if (n.refType === 'ANNOUNCEMENT' || link.startsWith('/announcements')) {
    return { label: '공고', color: 'var(--color-warn)' }
  }
  if (n.refType === 'TRANSACTION' || link.startsWith('/transactions')) {
    return { label: '새 실거래', color: 'var(--color-lime)' }
  }
  if (link.startsWith('/market-outlook') || link.startsWith('/calendar')) {
    return { label: '정책·금리', color: 'var(--color-chart-2)' }
  }
  return { label: CHANNEL_LABEL[n.channel] ?? '알림', color: 'var(--color-muted)' }
}

function relativeTime(iso: string): string {
  const diffMin = Math.floor((Date.now() - new Date(iso).getTime()) / 60000)
  if (diffMin < 1) return '방금'
  if (diffMin < 60) return `${diffMin}분 전`
  const h = Math.floor(diffMin / 60)
  if (h < 24) return `${h}시간 전`
  const d = Math.floor(h / 24)
  if (d < 7) return `${d}일 전`
  return iso.slice(5, 10).replace('-', '.')
}

function dateGroupLabel(iso: string): string {
  const d = new Date(iso)
  const today = new Date()
  const t0 = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  const d0 = new Date(d.getFullYear(), d.getMonth(), d.getDate())
  const diff = Math.round((t0.getTime() - d0.getTime()) / 86400000)
  if (diff === 0) return '오늘'
  if (diff === 1) return '어제'
  return `${d.getMonth() + 1}월 ${d.getDate()}일`
}

interface NotificationInboxProps {
  embedded?: boolean
}

/** M9 알림함 + W8 설정 우측 패널. */
export function NotificationInbox({ embedded = false }: NotificationInboxProps) {
  const { data, isLoading, isError, refetch } = useNotifications()
  const navigate = useNavigate()
  const groups = new Map<string, typeof data>()
  const openNotification = (notification: NotificationLogItem) => {
    if (notification.source === 'V2' && notification.readState === 'UNREAD') {
      void apiFetch<void>(`/v1/notifications/${notification.id}/read`, {
        method: 'PATCH',
        withAnonymousId: true,
      }).then(() => refetch())
    }
    if (notification.link?.startsWith('/') && !notification.link.startsWith('//')) {
      navigate(notification.link)
    }
  }
  for (const n of data ?? []) {
    const key = dateGroupLabel(n.sentAt)
    groups.set(key, [...(groups.get(key) ?? []), n])
  }

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <div className="flex items-center justify-between">
        {embedded ? (
          <h2 className="text-base font-extrabold tracking-tight">알림함</h2>
        ) : (
          <h1 className="text-[22px] font-extrabold tracking-tight">알림</h1>
        )}
        {embedded ? (
          <span className="font-mono text-[11px] text-faint">최근 {data?.length ?? '…'}건</span>
        ) : (
          <Link to="/settings" className="text-xs font-bold text-faint">
            설정 ›
          </Link>
        )}
      </div>

      {isLoading && (
        <div className="flex flex-col gap-2">
          <Skeleton className="h-[74px]" />
          <Skeleton className="h-[74px]" />
          <Skeleton className="h-[74px]" />
        </div>
      )}

      {isError && (
        <ErrorState
          icon={<BellOff />}
          title="알림을 불러오지 못했어요"
          onRetry={() => refetch()}
        />
      )}

      {data && data.length === 0 && (
        <EmptyState
          icon={<Inbox />}
          title="아직 받은 알림이 없어요"
          description="관심지역에 새 공고나 실거래가 등록되면 알려드릴게요"
          action={
            <Button variant="secondary" onClick={() => navigate('/settings')}>
              알림 설정 보기
            </Button>
          }
        />
      )}

      {[...groups.entries()].map(([label, items]) => (
        <section key={label} className="flex flex-col gap-2.5">
          <p className="text-[11px] font-bold text-faint">{label}</p>
          <ul className="flex flex-col gap-2">
            {items?.map((n) => {
              const kind = notificationKind(n)
              const read = n.readState === 'READ'
              return (
                <li
                  key={`${n.source ?? 'LEGACY'}:${n.id}`}
                  className={`${embedded ? 'rounded-inner' : 'rounded-card'} border bg-surface px-3.5 py-3 ${n.link ? 'cursor-pointer' : ''} ${read ? 'opacity-65' : ''}`}
                  style={{ borderColor: n.status === 'FAILED' ? 'rgba(248,113,113,.25)' : 'rgba(255,255,255,.07)' }}
                  onClick={() => openNotification(n)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter' || event.key === ' ') openNotification(n)
                  }}
                  role={n.link ? 'link' : undefined}
                  tabIndex={n.link ? 0 : undefined}
                >
                  <div className="flex items-baseline justify-between gap-2">
                    <span className="flex min-w-0 items-center gap-1.5 text-[11px] font-extrabold" style={{ color: kind.color }}>
                      {!read && n.source === 'V2' && (
                        <span aria-hidden className="h-1.5 w-1.5 shrink-0 rounded-full" style={{ background: kind.color }} />
                      )}
                      <span className="truncate">{kind.label}</span>
                    </span>
                    <span className="shrink-0 font-mono text-[10px] text-faint">{relativeTime(n.sentAt)}</span>
                  </div>
                  {(n.title ?? n.body) && (
                    <p className="mt-1 line-clamp-2 text-[13px] font-bold leading-snug text-ink">{n.title ?? n.body}</p>
                  )}
                  <div className="mt-2 flex items-center gap-1.5">
                    <TagBadge color="var(--color-muted)">{CHANNEL_LABEL[n.channel] ?? n.channel}</TagBadge>
                    {n.status === 'FAILED' && <TagBadge color="var(--color-down)">발송실패</TagBadge>}
                  </div>
                </li>
              )
            })}
          </ul>
        </section>
      ))}
    </div>
  )
}

/** M9 알림함 — 앱 하단 탭 '알림' / 웹 헤더 종 아이콘. */
export default function Notifications() {
  return (
    <div className="mx-auto w-full max-w-2xl">
      <NotificationInbox />
    </div>
  )
}
