import { Suspense } from 'react'
import { Link, NavLink, Outlet } from 'react-router-dom'
import { ArrowLeftRight, Bell, CalendarDays, FileText, Home, Settings } from 'lucide-react'
import { useHousePriceOutlook } from '../lib/hooks'
import { cx, Skeleton } from './ui'
import PushForegroundBanner from './PushForegroundBanner'
import StatusBanners from './StatusBanners'

// Phase B~D 탭 구성: 홈·공고·캘린더·실거래·알림 (뉴스 탭은 Phase E에서 교체 — 프론트기획 §5)
const appTabs = [
  { to: '/', label: '홈', Icon: Home, end: true },
  { to: '/announcements', label: '공고', Icon: FileText, end: false },
  { to: '/calendar', label: '캘린더', Icon: CalendarDays, end: false },
  { to: '/transactions', label: '실거래', Icon: ArrowLeftRight, end: false },
  { to: '/notifications', label: '알림', Icon: Bell, end: false },
]

const webNav = [
  { to: '/', label: '홈', end: true },
  { to: '/announcements', label: '공고', end: false },
  { to: '/calendar', label: '캘린더', end: false },
  { to: '/transactions', label: '실거래', end: false },
  { to: '/market-outlook', label: '심리지수', end: false },
  { to: '/news', label: '뉴스', end: false },
]

function Brand() {
  return (
    <Link to="/" className="flex items-center gap-2">
      <span className="flex h-[26px] w-[26px] items-center justify-center rounded-lg bg-lime text-[15px] font-extrabold text-on-lime">
        Z
      </span>
      <span className="text-[17px] font-extrabold tracking-tight text-ink">집별</span>
    </Link>
  )
}

function CsiBadge() {
  const { data } = useHousePriceOutlook()
  if (!data) return null
  const chg = data.current.changeFromPrevMonth
  const downward = chg != null && chg < 0
  return (
    <Link
      to="/market-outlook"
      className="flex items-center gap-1 rounded-btn bg-surface-2 px-2 py-1 font-mono text-xs font-semibold"
    >
      <span className="text-muted">CSI</span>
      <span className={downward ? 'text-down' : 'text-up'}>
        {Math.round(data.current.value)}
        {chg != null && (downward ? '▼' : '▲')}
      </span>
    </Link>
  )
}

function PageFallback() {
  return (
    <div className="flex flex-col gap-3 py-6">
      <Skeleton className="h-28" />
      <Skeleton className="h-24" />
      <Skeleton className="h-24" />
    </div>
  )
}

export default function Layout() {
  return (
    <div className="flex h-full flex-col bg-bg">
      <PushForegroundBanner />

      {/* 웹 상단 내비 (W1, lg 이상) */}
      <header className="hidden items-center gap-7 border-b border-line-card px-8 py-[15px] lg:flex">
        <Brand />
        <nav className="flex items-center gap-1.5 text-[13px]">
          {webNav.map((n) => (
            <NavLink
              key={n.to}
              to={n.to}
              end={n.end}
              className={({ isActive }) =>
                cx(
                  'rounded-btn px-3.5 py-[7px] transition',
                  isActive ? 'bg-lime-tint font-extrabold text-lime' : 'font-bold text-muted hover:text-ink-2',
                )
              }
            >
              {n.label}
            </NavLink>
          ))}
        </nav>
        <div className="ml-auto flex items-center gap-2">
          <CsiBadge />
          <NavLink
            to="/notifications"
            aria-label="알림함"
            className={({ isActive }) =>
              cx(
                'flex h-8 w-8 items-center justify-center rounded-btn transition hover:bg-surface-2',
                isActive ? 'text-lime' : 'text-muted',
              )
            }
          >
            <Bell size={16} strokeWidth={1.8} />
          </NavLink>
          <NavLink
            to="/settings"
            aria-label="설정"
            className={({ isActive }) =>
              cx(
                'flex h-8 w-8 items-center justify-center rounded-btn transition hover:bg-surface-2',
                isActive ? 'text-lime' : 'text-muted',
              )
            }
          >
            <Settings size={16} strokeWidth={1.8} />
          </NavLink>
        </div>
      </header>

      {/* 앱 상단 헤더 (M2, lg 미만) */}
      <header className="flex items-center justify-between px-[18px] pt-[calc(env(safe-area-inset-top)_+_10px)] pb-2.5 lg:hidden">
        <Brand />
        <div className="flex items-center gap-2.5">
          <CsiBadge />
          <NavLink to="/settings" aria-label="설정" className="flex h-8 w-8 items-center justify-center text-muted">
            <Settings size={20} strokeWidth={1.8} />
          </NavLink>
        </div>
      </header>

      <main className="flex-1 overflow-y-auto">
        <div className="mx-auto w-full max-w-7xl px-[18px] pb-[calc(68px+min(env(safe-area-inset-bottom),16px))] lg:px-8 lg:py-6 lg:pb-10">
          <StatusBanners />
          <Suspense fallback={<PageFallback />}>
            <Outlet />
          </Suspense>
        </div>
      </main>

      {/* 앱 하단 탭바 (lg 미만) */}
      <nav className="fixed inset-x-0 bottom-0 z-40 flex border-t border-line-card bg-bg/95 pb-[min(env(safe-area-inset-bottom),16px)] backdrop-blur-md lg:hidden">
        {appTabs.map(({ to, label, Icon, end }) => (
          <NavLink
            key={to}
            to={to}
            end={end}
            className={({ isActive }) =>
              cx(
                'flex h-[52px] flex-1 flex-col items-center justify-center gap-0.5',
                isActive ? 'text-lime' : 'text-ghost',
              )
            }
          >
            <Icon size={19} strokeWidth={1.8} />
            <span className="text-[10px] font-bold">{label}</span>
          </NavLink>
        ))}
      </nav>
    </div>
  )
}
