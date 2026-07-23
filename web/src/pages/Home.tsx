import { useState, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { Plus, RadioTower, WifiOff } from 'lucide-react'
import { ComplexSearch } from '../components/ComplexSearch'
import { SUPPLY_TYPE_LABELS, TRADE_TYPE_LABELS } from '../lib/constants'
import { deltaLabel } from '../lib/delta'
import { useFeedHome, useHousePriceOutlook, useOnline, useSourceStatus, useWatchComplexes } from '../lib/hooks'
import {
  cx,
  ErrorState,
  LoadingSwitch,
  PartialFailureToast,
  Skeleton,
  SourceStrip,
  StarRating,
  TagBadge,
} from '../components/ui'
import type { ComplexSummaryItem, RecentTransaction, RegionSummaryItem, UrgentEvent } from '../lib/types'

function formatMd(iso: string | null): string {
  if (!iso) return ''
  const m = /^\d{4}-(\d{2})-(\d{2})/.exec(iso)
  return m ? `${Number(m[1])}/${Number(m[2])}` : iso
}

function formatCollectedAt(iso: string | null): string {
  if (!iso) return '수집 정보 없음'
  const d = new Date(iso)
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  const today = new Date()
  const sameDay = d.toDateString() === today.toDateString()
  return sameDay ? `오늘 ${hm}` : `${d.getMonth() + 1}/${d.getDate()} ${hm}`
}

function relativeSeen(iso: string): string {
  const diffMin = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 60000))
  if (diffMin < 1) return '방금 감지'
  if (diffMin < 60) return `${diffMin}분 전 감지`
  const h = Math.floor(diffMin / 60)
  if (h < 24) return `${h}시간 전 감지`
  return `${Math.floor(h / 24)}일 전 감지`
}

const eok = (manwon: number): string => {
  const value = manwon / 10000
  return `${Number.isInteger(value) ? value : value.toFixed(1)}억`
}

function isNewSeen(iso: string): boolean {
  return Date.now() - new Date(iso).getTime() < 24 * 60 * 60 * 1000
}

function HomeSkeleton() {
  return (
    <div className="flex flex-col gap-6">
      <Skeleton className="h-[150px] rounded-card" />
      <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3">
        <Skeleton className="h-[76px] rounded-card" />
        <Skeleton className="h-[76px] rounded-card" />
        <Skeleton className="h-[76px] rounded-card" />
      </div>
      <div className="flex flex-col gap-2">
        <Skeleton className="h-16 rounded-card" />
        <Skeleton className="h-16 rounded-card" />
        <Skeleton className="h-16 rounded-card" />
      </div>
    </div>
  )
}

function SectionHeader({ label, counter, to, linkLabel }: { label: string; counter?: string; to: string; linkLabel: string }) {
  return (
    <div className="mb-3 flex items-center justify-between">
      <div className="flex items-baseline gap-2">
        <h2 className="text-[11px] font-bold text-muted">{label}</h2>
        {counter && <span className="font-mono text-[11px] font-semibold text-faint">{counter}</span>}
      </div>
      <Link to={to} className="text-xs font-bold text-lime">
        {linkLabel} ›
      </Link>
    </div>
  )
}

function HeroChip({ label, children }: { label: string; children: ReactNode }) {
  return (
    <span className="flex min-w-0 flex-1 items-center justify-between gap-2 rounded-inner bg-white/4 px-3 py-2 text-[11px] text-muted">
      <span className="truncate">{label}</span>
      <b className="shrink-0 font-mono text-[13px] font-bold text-ink">{children}</b>
    </span>
  )
}

/** W1/M2 히어로 카드 — 공고 딥링크 + 원천 분양정보/보증금·발표일 칩. */
function UrgentCard({ event, featured = false }: { event: UrgentEvent; featured?: boolean }) {
  const deadline = event.eventType === 'APPLICATION_DEADLINE'
  const chips: ReactNode[] = []
  if (event.priceCap) {
    chips.push(
      <HeroChip key="price-cap" label="특징">
        분양가상한제
      </HeroChip>,
    )
  }
  if (chips.length === 0 && event.depositManwon != null) {
    chips.push(
      <HeroChip key="deposit" label="임대보증금">
        {event.depositManwon.toLocaleString()}만
      </HeroChip>,
    )
  }
  if (chips.length < 2 && event.winnerAnnounceDate) {
    chips.push(
      <HeroChip key="announce" label="발표">
        {formatMd(event.winnerAnnounceDate)}
      </HeroChip>,
    )
  }
  return (
    <Link
      to={event.refId ? `/announcements/${event.refId}` : '/calendar'}
      className={`block w-full min-w-0 overflow-hidden rounded-card border bg-surface p-4 transition hover:bg-surface-2 ${
        featured ? 'border-warn/35' : 'border-line-card'
      }`}
    >
      <div className="flex items-center gap-2">
        <span
          className={`flex items-center gap-1.5 text-xs font-extrabold ${deadline ? 'text-warn' : 'text-muted'}`}
        >
          <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${deadline ? 'bg-warn' : 'bg-muted'}`} />
          {deadline ? '접수 마감' : '접수 시작'} {event.dDay === 0 ? '오늘' : `D-${event.dDay}`}
        </span>
        <StarRating value={event.stars} max={5} className="ml-auto" />
      </div>
      <p className="mt-3 truncate text-base font-extrabold text-ink">{event.title}</p>
      <p className="mt-0.5 truncate text-xs text-muted">
        {[
          event.regionName ?? '지역 미상',
          SUPPLY_TYPE_LABELS[event.supplyType ?? ''] ?? null,
          event.priceCap ? '분양가상한' : null,
          event.sourceName,
        ]
          .filter(Boolean)
          .join(' · ')}
      </p>
      {chips.length > 0 && <div className="mt-3 flex min-w-0 gap-2">{chips}</div>}
    </Link>
  )
}

function EmptyUrgentCard() {
  return (
    <div className="rounded-card border border-line-card bg-surface px-4 py-5">
      <p className="text-sm font-extrabold text-ink">마감 임박 일정이 없어요</p>
      <p className="mt-1 text-xs leading-relaxed text-muted">
        관심지역 또는 전체 지역 캘린더에서 예정 일정을 확인할 수 있어요.
      </p>
    </div>
  )
}

function RegionCards({ regions }: { regions: RegionSummaryItem[] }) {
  return (
    <div className="grid grid-cols-3 gap-2.5 lg:grid-cols-1">
      {regions.map((r) => (
        <Link
          key={r.regionName}
          to="/watch"
          className="min-w-0 rounded-card border border-line-card bg-surface px-3 py-3.5 transition hover:bg-surface-2 lg:px-4"
        >
          <p className="truncate text-sm font-extrabold text-ink">{r.regionName}</p>
          <dl className="mt-2 grid grid-cols-1 gap-1 font-mono text-[11px] lg:grid-cols-3">
            <div className="flex items-center justify-between lg:block">
              <dt className="text-faint">공고</dt>
              <dd className="font-bold text-ink lg:mt-0.5">{r.announcementCount}</dd>
            </div>
            <div className="flex items-center justify-between lg:block">
              <dt className="text-faint">마감</dt>
              <dd className="font-bold text-warn lg:mt-0.5">{r.deadlineCount}</dd>
            </div>
            <div className="flex items-center justify-between lg:block">
              <dt className="text-faint">실거래</dt>
              <dd className="font-bold text-lime lg:mt-0.5">{r.recentTransactionCount}</dd>
            </div>
          </dl>
        </Link>
      ))}
      {regions.length < 3 && (
        <Link
          to="/watch?mode=edit"
          className="flex min-h-[92px] flex-col items-center justify-center rounded-card border border-dashed border-line-float bg-surface/55 text-xs font-bold text-faint transition hover:bg-surface-2"
        >
          <Plus size={16} strokeWidth={2} />
          <span className="mt-1">지역 추가</span>
        </Link>
      )}
    </div>
  )
}

function WatchComplexCards({
  items,
  loading,
  onAdd,
}: {
  items: ComplexSummaryItem[]
  loading: boolean
  onAdd: () => void
}) {
  return (
    <section>
      <div className="mb-2.5 flex items-center justify-between">
        <h2 className="text-[15px] font-extrabold">관심단지</h2>
        <button type="button" onClick={onAdd} className="text-xs font-bold text-lime">
          추가 +
        </button>
      </div>
      {loading ? (
        <div className="flex flex-col gap-2">
          <Skeleton className="h-[66px] rounded-inner" />
          <Skeleton className="h-[66px] rounded-inner" />
        </div>
      ) : items.length === 0 ? (
        <button
          type="button"
          onClick={onAdd}
          className="flex min-h-[74px] w-full items-center justify-center rounded-inner border border-dashed border-line-input text-xs font-bold text-faint transition hover:bg-surface-2"
        >
          관심단지 추가
        </button>
      ) : (
        <ul className="flex flex-col gap-2">
          {items.slice(0, 2).map((c) => {
            const qs = new URLSearchParams({ gu: c.guName, norm: c.complexNorm, name: c.displayName })
            return (
              <li key={`${c.guName}|${c.complexNorm}`}>
                <Link
                  to={`/complex?${qs.toString()}`}
                  className="flex items-center justify-between gap-3 rounded-inner border border-line-card bg-surface px-3.5 py-3 transition hover:bg-surface-2"
                >
                  <span className="min-w-0">
                    <span className="block truncate text-[13px] font-extrabold text-ink">{c.displayName}</span>
                    <span className="mt-0.5 block truncate text-[11px] text-faint">
                      {c.guName} · 최근 거래 {c.recentTransactionCount}건
                      {c.openAnnouncementCount > 0 && ` · 공고 ${c.openAnnouncementCount}`}
                    </span>
                  </span>
                  <span className="shrink-0 text-right">
                    <span className="block font-mono text-[13px] font-bold text-ink">
                      {c.latestSalePriceManwon == null ? '—' : eok(c.latestSalePriceManwon)}
                    </span>
                    <span className="block text-[10px] text-faint">최근 매매</span>
                  </span>
                </Link>
              </li>
            )
          })}
        </ul>
      )}
    </section>
  )
}

function HomeTransactionRow({ t }: { t: RecentTransaction }) {
  const seen = relativeSeen(t.firstSeenAt)
  const delta = deltaLabel(t)
  return (
    <li className="flex items-center gap-3 rounded-card border border-line-card bg-surface px-3.5 py-3">
      <TagBadge color={isNewSeen(t.firstSeenAt) ? 'var(--color-lime)' : 'var(--color-muted)'} className="shrink-0">
        {isNewSeen(t.firstSeenAt) ? 'NEW' : (TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType)}
      </TagBadge>
      <div className="min-w-0 flex-1">
        <p className="truncate text-sm font-bold text-ink">
          {t.complexName ?? '단지 미상'}
          {t.areaM2 != null && ` ${Math.round(t.areaM2)}㎡`}
          {t.floor != null && ` ${t.floor}층`}
        </p>
        <p className="mt-0.5 truncate text-[11px] text-muted">
          {t.regionName}
          {t.dong ? ` ${t.dong}` : ''} · {TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType}
          {t.contractDate && ` · 계약 ${formatMd(t.contractDate)}`} · {seen}
        </p>
      </div>
      <span className="flex shrink-0 flex-col items-end">
        {t.priceText && <span className="font-mono text-sm font-extrabold text-ink">{t.priceText}</span>}
        {delta && <span className={`font-mono text-[11px] font-semibold ${delta.cls}`}>{delta.text}</span>}
      </span>
    </li>
  )
}

/** CSI 미니 스파크라인 — 최근 추이를 막대로, 최신값일수록 라임에 가깝게. */
function CsiSparkline({ points }: { points: number[] }) {
  if (points.length < 2) return null
  const min = Math.min(...points)
  const max = Math.max(...points)
  const span = max - min || 1
  return (
    <div className="flex h-9 items-end gap-[3px]" aria-hidden>
      {points.map((v, i) => {
        const heightPct = 30 + ((v - min) / span) * 70
        const isLast = i === points.length - 1
        return (
          <span
            key={i}
            className={cx('w-1.5 rounded-[2px]', isLast ? 'bg-lime' : i >= points.length - 3 ? 'bg-lime/45' : 'bg-track')}
            style={{ height: `${heightPct}%` }}
          />
        )
      })}
    </div>
  )
}

function MarketOutlookCard({ data }: { data: NonNullable<ReturnType<typeof useFeedHome>['data']>['marketOutlook'] }) {
  // 홈 피드 카드에는 추이·전월대비가 없어, 헤더 CsiBadge와 캐시를 공유하는 outlook 훅에서 가져온다.
  const { data: outlook } = useHousePriceOutlook()
  if (!data) return null
  const change = outlook?.current.changeFromPrevMonth ?? null
  const up = change == null || change >= 0
  const spark = (outlook?.history ?? []).slice(-9).map((h) => h.value)
  return (
    <Link
      to="/market-outlook"
      className="block rounded-card border border-lime/30 bg-surface p-5 transition hover:bg-surface-2"
    >
      <p className="text-[11px] font-bold text-muted">{data.name}</p>
      <div className="mt-2 flex items-end justify-between gap-3">
        <div className="flex items-baseline gap-2">
          <span className="font-mono text-[46px] font-bold leading-none text-ink">{data.value}</span>
          {change != null && (
            <span className={cx('font-mono text-xs font-bold', up ? 'text-up' : 'text-down')}>
              {up ? '▲' : '▼'}
              {Math.abs(change)}
            </span>
          )}
        </div>
        <CsiSparkline points={spark} />
      </div>
      <p className={cx('mt-1.5 text-xs font-bold', up ? 'text-up' : 'text-down')}>
        {data.band}
        {change != null && <span className="text-faint"> · 전월 대비</span>}
      </p>
      <p className="mt-3 text-[11px] leading-snug text-faint">{data.disclaimer}</p>
    </Link>
  )
}

/** W1/M2 홈 — 마감임박 히어로 + 관심지역 + 실거래 + CSI + 소스 스트립. */
export default function Home() {
  const { data, isLoading, isError, refetch } = useFeedHome()
  const online = useOnline()
  const { data: sources } = useSourceStatus()
  const watched = useWatchComplexes()
  const [complexSearchOpen, setComplexSearchOpen] = useState(false)

  if (!online && !data) {
    return (
      <ErrorState
        icon={<WifiOff />}
        title="인터넷 연결이 끊겼어요"
        description="연결되면 자동으로 최신 데이터를 받아옵니다."
        retryLabel="지금 다시 연결"
        onRetry={() => refetch()}
      />
    )
  }
  if (isLoading && !data) return <LoadingSwitch skeleton={<HomeSkeleton />} />
  if (isError && !data) {
    return (
      <ErrorState
        icon={<RadioTower />}
        title="피드를 불러오지 못했어요"
        description="잠시 후 다시 시도해 주세요"
        onRetry={() => refetch()}
      />
    )
  }
  if (!data) return null

  const urgentEvents = [...data.urgentEvents]
    .filter((e) => e.dDay >= 0)
    .sort((a, b) => a.dDay - b.dDay || b.stars - a.stars)[0]
  const urgentList = [...data.urgentEvents]
    .filter((e) => e.dDay >= 0)
    .sort((a, b) => a.dDay - b.dDay || b.stars - a.stars)
    .slice(0, 2)

  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-col gap-6 lg:grid lg:grid-cols-[1fr_360px] lg:items-start">
        <div className="flex min-w-0 flex-col gap-6">
          <section>
            <SectionHeader label="마감 임박" to="/calendar" linkLabel="캘린더에서 전체 보기" />
            {urgentList.length > 0 ? (
              <div className="grid gap-3 lg:grid-cols-2">
                {urgentList.map((event, i) => (
                  <div key={event.eventId} className={i > 0 ? 'hidden min-w-0 lg:block' : 'min-w-0'}>
                    <UrgentCard event={event} featured={i === 0 || event === urgentEvents} />
                  </div>
                ))}
              </div>
            ) : (
              <EmptyUrgentCard />
            )}
          </section>

          <section className="lg:hidden">
            <SectionHeader
              label="관심지역"
              counter={`${data.regionSummary.length}/3`}
              to="/watch"
              linkLabel="편집"
            />
            {data.regionSummary.length === 0 ? (
              <p className="text-xs text-faint">관심지역을 등록하면 지역별 요약이 표시돼요</p>
            ) : (
              <RegionCards regions={data.regionSummary} />
            )}
          </section>

          <section>
            <SectionHeader label="방금 등록된 실거래" to="/transactions" linkLabel="전체" />
            {data.recentTransactions.length === 0 ? (
              <p className="text-xs text-faint">관심지역의 새 실거래가 아직 없어요</p>
            ) : (
              <ul className="flex flex-col gap-2">
                {data.recentTransactions.slice(0, 6).map((t) => (
                  <HomeTransactionRow key={t.transactionId} t={t} />
                ))}
              </ul>
            )}
          </section>
        </div>

        <aside className="hidden flex-col gap-4 lg:flex">
          <MarketOutlookCard data={data.marketOutlook} />
          <section>
            <SectionHeader label="관심지역" counter={`${data.regionSummary.length}/3`} to="/watch" linkLabel="편집" />
            <RegionCards regions={data.regionSummary} />
          </section>
          <WatchComplexCards
            items={watched.data ?? []}
            loading={watched.isLoading}
            onAdd={() => setComplexSearchOpen(true)}
          />
        </aside>
      </div>

      {data.dataFreshness.hasPartialFailure && <PartialFailureToast onRetry={() => refetch()} />}

      {data.dataFreshness.notices.map((n) => (
        <p key={n} className="text-xs leading-snug text-faint">
          ⓘ {n}
        </p>
      ))}

      {/* 푸터 소스 스트립 */}
      <footer className="flex flex-col gap-2 border-t border-line pt-3 lg:flex-row lg:items-center lg:justify-between">
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
          <span className="inline-flex items-center gap-1.5 font-mono text-[11px] font-medium text-faint">
            <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-live" />
            마지막 수집 {formatCollectedAt(data.dataFreshness.lastSuccessfulCollectAt)}
          </span>
          {sources && (
            <SourceStrip
              items={sources.map((s) => ({ name: s.name, grade: s.grade, available: s.displayAvailable }))}
            />
          )}
        </div>
        <span className="text-[11px] text-faint">참고용 정보이며 투자 판단의 근거가 아닙니다</span>
      </footer>

      {complexSearchOpen && <ComplexSearch onClose={() => setComplexSearchOpen(false)} />}
    </div>
  )
}
