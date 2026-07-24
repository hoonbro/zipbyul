import { useMemo, useState } from 'react'
import { Building2, ChevronLeft, Star } from 'lucide-react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { Bar, BarChart, Cell, LabelList, ResponsiveContainer, XAxis, YAxis } from 'recharts'
import { DdayBadge, ErrorState, FilterChip, LoadingSwitch, Skeleton, TagBadge, cx } from '../components/ui'
import { SUPPLY_TYPE_LABELS, TRADE_TYPE_LABELS } from '../lib/constants'
import {
  useAddWatchComplex,
  useComplexDetail,
  useRemoveWatchComplex,
  useWatchComplexes,
} from '../lib/hooks'
import type { ComplexActiveAnnouncement, ComplexBandSummary, RecentTransaction } from '../lib/types'

function ddayOf(iso: string | null): number | null {
  if (!iso) return null
  const [y, m, d] = iso.split('-').map(Number)
  const today = new Date()
  const t0 = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  return Math.round((new Date(y, m - 1, d).getTime() - t0.getTime()) / 86400000)
}

// 추이 막대 과거→현재 그라데이션 (W6): 최근값일수록 라임에 가깝게.
const TREND_RAMP = ['#232B33', '#3D4A2A', '#5C7A28', '#79A32C', '#9BCB38', 'var(--color-lime)']
const trendColor = (i: number, n: number): string =>
  n <= 1 ? 'var(--color-lime)' : TREND_RAMP[Math.round((i / (n - 1)) * (TREND_RAMP.length - 1))]

// 전용면적 ㎡ 밴드 (백엔드 AREA_BAND와 라벨·경계 일치)
const BAND_ORDER = ['~60㎡', '60~85㎡', '85~135㎡', '135㎡~']

const TRADE_COLOR: Record<string, string> = {
  SALE: 'var(--color-lime)',
  JEONSE: 'var(--color-chart-2)',
  MONTHLY: 'var(--color-live)',
  PRESALE: 'var(--color-news-policy)',
}

function formatEok(manwon: number | null): string {
  if (manwon == null) return '—'
  if (manwon < 10000) return `${manwon.toLocaleString()}만`
  const eok = Math.floor(manwon / 10000)
  const rest = manwon % 10000
  return rest === 0 ? `${eok}억` : `${eok}억 ${rest.toLocaleString()}만`
}

function WatchToggle({ guName, complexNorm, displayName }: { guName: string; complexNorm: string; displayName: string }) {
  const { data: watched } = useWatchComplexes()
  const add = useAddWatchComplex()
  const remove = useRemoveWatchComplex()
  const isWatched = watched?.some((w) => w.guName === guName && w.complexNorm === complexNorm) ?? false
  const pending = add.isPending || remove.isPending
  return (
    <button
      type="button"
      disabled={pending || !watched}
      onClick={() =>
        isWatched ? remove.mutate({ guName, complexNorm }) : add.mutate({ guName, complexNorm, displayName })
      }
      className={cx(
        'flex h-9 shrink-0 items-center gap-1.5 rounded-btn border px-3 text-xs font-extrabold transition disabled:opacity-35',
        isWatched
          ? 'border-lime/35 bg-lime-tint text-lime'
          : 'border-line-input bg-surface-2 text-muted hover:bg-surface-3',
      )}
    >
      <Star size={14} strokeWidth={1.8} fill={isWatched ? 'currentColor' : 'none'} />
      {isWatched ? '관심단지' : '관심 등록'}
    </button>
  )
}

/** W6/M7 단지 상세 — 평형대 탭 + 중위가 추이(막대) + 전세가율/갭 + 최근 거래. */
export default function ComplexDetail() {
  const [sp] = useSearchParams()
  const navigate = useNavigate()
  const gu = sp.get('gu')
  const norm = sp.get('norm')
  const fallbackName = sp.get('name') ?? ''

  const { data, isLoading, isError, refetch } = useComplexDetail(gu, norm)

  const bands = useMemo(() => {
    if (!data) return []
    const present = new Set<string>([
      ...data.bandSummary.map((b) => b.areaBand),
      ...data.saleTrend.map((p) => p.areaBand),
    ])
    return BAND_ORDER.filter((b) => present.has(b))
  }, [data])

  const defaultBand = useMemo(() => {
    if (!data || bands.length === 0) return ''
    const top = [...data.bandSummary].sort((a, b) => b.saleCount - a.saleCount)[0]
    return top?.areaBand ?? bands[0]
  }, [data, bands])

  const [band, setBand] = useState<string>('')
  const activeBand = band || defaultBand

  if (isLoading) {
    return (
      <LoadingSwitch
        skeleton={
          <div className="flex flex-col gap-4">
            <Skeleton className="h-8 w-1/2" />
            <div className="grid grid-cols-2 gap-2.5">
              <Skeleton className="h-[72px] rounded-card" />
              <Skeleton className="h-[72px] rounded-card" />
              <Skeleton className="h-[72px] rounded-card" />
              <Skeleton className="h-[72px] rounded-card" />
            </div>
            <Skeleton className="h-56 rounded-card" />
          </div>
        }
      />
    )
  }
  if (isError || !data) {
    return <ErrorState icon={<Building2 />} title="단지 정보를 불러오지 못했어요" onRetry={() => refetch()} />
  }

  const trend = data.saleTrend.filter((p) => p.areaBand === activeBand)
  const recent = activeBand
    ? data.recentTransactions.filter((t) => bandOf(t.areaM2) === activeBand)
    : data.recentTransactions
  // 실거래가 전혀 없는 단지(공고로만 매칭된 신축 등)는 시세·평형 섹션 대신 안내를 보여준다.
  const hasMarketData = data.recentTransactionCount > 0 || data.bandSummary.length > 0

  return (
    <div className="flex flex-col gap-5">
      <button type="button" onClick={() => navigate(-1)} className="inline-flex items-center gap-1 self-start text-sm font-bold text-muted">
        <ChevronLeft size={16} strokeWidth={1.8} /> 뒤로
      </button>

      <header className="flex items-start justify-between gap-3">
        <div>
          <h1 className="text-[22px] font-extrabold tracking-tight">{data.displayName || fallbackName}</h1>
          <p className="mt-1 text-[13px] text-muted">
            {[data.guName, data.dongName].filter(Boolean).join(' ')}
            {data.buildYear != null && ` · ${data.buildYear}년 준공`}
            {data.householdCount != null && ` · ${data.householdCount.toLocaleString()}세대`}
            {` · 최근 6개월 거래 ${data.recentTransactionCount}건`}
          </p>
        </div>
        <WatchToggle guName={data.guName} complexNorm={data.complexNorm} displayName={data.displayName} />
      </header>

      {data.announcements.length > 0 && <ComplexAnnouncements items={data.announcements} />}

      {!hasMarketData && (
        <p className="rounded-card border border-line-card bg-surface px-4 py-5 text-[13px] leading-relaxed text-muted">
          아직 이 단지의 실거래가 없어 시세·평형 정보는 준비 중이에요.
          {data.announcements.length > 0 && ' 위 진행중 공고에서 공급 정보를 확인해 보세요.'}
        </p>
      )}

      {bands.length > 0 && (
        <div className="flex flex-wrap gap-2">
          {bands.map((b) => (
            <FilterChip key={b} selected={activeBand === b} onClick={() => setBand(b)}>
              {b}
            </FilterChip>
          ))}
        </div>
      )}

      {hasMarketData && (
      <div className="flex flex-col gap-5 lg:grid lg:grid-cols-2 lg:items-start">
        {/* 평형대 요약 — 전 평형대 병렬 카드 + 표본 수 (활성 밴드 강조) */}
        <section className="flex flex-col gap-2.5">
          <h2 className="text-sm font-bold text-muted">평형대 요약</h2>
          {bands.map((b) => {
            const s = data.bandSummary.find((x) => x.areaBand === b)
            return <BandSummaryCard key={b} band={b} summary={s} active={b === activeBand} onSelect={() => setBand(b)} />
          })}
          <p className="text-[11px] leading-relaxed text-faint">
            중위값은 최근 6개월 신고 기준. 표본 3건 미만 평형대는 표시하지 않습니다.
          </p>
        </section>

        {/* 매매 월별 중위가 추이 (막대) */}
        <section className="rounded-card border border-line-card bg-surface px-4 pb-4 pt-3.5">
          <div className="mb-2 flex items-center justify-between">
            <span className="text-sm font-bold">매매 중위가 추이 {activeBand && `· ${activeBand}`}</span>
            <span className="text-[11px] text-faint">최근 12개월</span>
          </div>
          {trend.length === 0 ? (
            <p className="py-8 text-center text-xs text-faint">표시할 매매 거래가 없어요</p>
          ) : (
            <div className="h-52">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={trend} margin={{ top: 20, right: 8, bottom: 0, left: -8 }}>
                  <XAxis
                    dataKey="month"
                    tick={{ fontSize: 10, fill: 'var(--color-muted)' }}
                    stroke="rgba(255,255,255,0.1)"
                    tickFormatter={(v: string) => v.slice(2).replace('-', '.')}
                  />
                  <YAxis
                    tick={{ fontSize: 10, fill: 'var(--color-muted)' }}
                    stroke="rgba(255,255,255,0.1)"
                    domain={['dataMin - 5000', 'dataMax + 5000']}
                    tickFormatter={(v: number) => `${(v / 10000).toFixed(0)}억`}
                    width={36}
                  />
                  <Bar dataKey="medianManwon" radius={[4, 4, 0, 0]}>
                    {trend.map((p, i) => (
                      <Cell key={p.month} fill={trendColor(i, trend.length)} />
                    ))}
                    <LabelList
                      dataKey="medianManwon"
                      position="top"
                      offset={6}
                      formatter={(v) => (Number(v) / 10000).toFixed(1)}
                      style={{ fontSize: 10, fontFamily: 'var(--font-mono)', fill: 'var(--color-faint)' }}
                    />
                  </Bar>
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
          <p className="mt-2 text-[11px] text-faint">단위: 억원 · 월별 중위가 · 표본 적은 달은 직전 값 유지</p>
        </section>
      </div>
      )}

      {/* 최근 거래 */}
      {hasMarketData && (
      <section>
        <h2 className="mb-3 text-base font-extrabold tracking-tight">최근 거래</h2>
        {recent.length === 0 ? (
          <p className="text-sm text-faint">최근 거래가 없어요</p>
        ) : (
          <ul className="flex flex-col gap-2.5">
            {recent.map((t) => (
              <RecentRow key={t.transactionId} t={t} />
            ))}
          </ul>
        )}
      </section>
      )}
    </div>
  )
}

function bandOf(areaM2: number | null): string | null {
  if (areaM2 == null) return null
  if (areaM2 < 60) return '~60㎡'
  if (areaM2 < 85) return '60~85㎡'
  if (areaM2 < 135) return '85~135㎡'
  return '135㎡~'
}

function priceLabel(t: RecentTransaction): string | null {
  if (!t.priceText) return null
  if (t.tradeType === 'MONTHLY' && t.monthlyRentManwon != null) {
    return `${t.priceText} / ${t.monthlyRentManwon.toLocaleString()}만`
  }
  return t.priceText
}

function isNew(t: RecentTransaction): boolean {
  return Date.now() - new Date(t.firstSeenAt).getTime() < 48 * 3600_000
}

/** 이 단지에 매칭된 진행중·예정 공고 (다단지 공고 포함, 마감 임박순). */
function ComplexAnnouncements({ items }: { items: ComplexActiveAnnouncement[] }) {
  return (
    <section>
      <h2 className="mb-2.5 text-sm font-bold text-muted">이 단지 진행중 공고</h2>
      <ul className="flex flex-col gap-2">
        {items.map((a) => {
          const d = ddayOf(a.applyEnd)
          const upcoming = ddayOf(a.applyStart) != null && ddayOf(a.applyStart)! > 0
          return (
            <li key={a.id}>
              <Link
                to={`/announcements/${a.id}`}
                className="flex items-center gap-3 rounded-card border border-line-card bg-surface px-4 py-3 transition hover:bg-surface-2"
              >
                <TagBadge color="var(--color-lime)" className="shrink-0">
                  {SUPPLY_TYPE_LABELS[a.supplyType] ?? a.supplyType}
                </TagBadge>
                <span className="min-w-0 flex-1 truncate text-sm font-bold text-ink">{a.title}</span>
                {upcoming ? (
                  <TagBadge color="var(--color-muted)" className="shrink-0">접수 예정</TagBadge>
                ) : d != null && d >= 0 ? (
                  <DdayBadge d={d} className="shrink-0" />
                ) : null}
                <span className="shrink-0 text-faint">›</span>
              </Link>
            </li>
          )
        })}
      </ul>
    </section>
  )
}

function metricLabel(ratio: number | null): string {
  return ratio != null ? `${(ratio * 100).toFixed(0)}%` : '—'
}

/** W6 평형대 요약 카드 — 밴드별 매매·전세 중위 + 전세가율·갭 + 표본 수. 탭과 동기(활성 강조). */
function BandSummaryCard({
  band,
  summary,
  active,
  onSelect,
}: {
  band: string
  summary: ComplexBandSummary | undefined
  active: boolean
  onSelect: () => void
}) {
  const metrics = [
    { k: '매매 중위', v: formatEok(summary?.saleMedianManwon ?? null), cls: 'text-lime' },
    { k: '전세 중위', v: formatEok(summary?.jeonseMedianManwon ?? null), cls: 'text-chart-2' },
    { k: '전세가율', v: metricLabel(summary?.jeonseRatio ?? null), cls: 'text-warn' },
    { k: '갭', v: formatEok(summary?.gapManwon ?? null), cls: 'text-ink' },
  ]
  return (
    <button
      type="button"
      onClick={onSelect}
      className={cx(
        'rounded-card border px-4 py-3.5 text-left transition',
        active ? 'border-lime/35 bg-surface' : 'border-line-card bg-surface hover:bg-surface-2',
      )}
    >
      <div className="mb-2.5 flex items-center justify-between">
        <span className="text-sm font-extrabold text-ink">{band}</span>
        {summary && (
          <span className="font-mono text-[10px] text-faint">
            매매 {summary.saleCount}건 · 전세 {summary.jeonseCount}건
          </span>
        )}
      </div>
      <div className="grid grid-cols-2 gap-2">
        {metrics.map((m) => (
          <div key={m.k} className="rounded-inner bg-white/4 px-3 py-2">
            <p className="text-[10px] font-bold text-faint">{m.k}</p>
            <p className={cx('mt-0.5 font-mono text-[15px] font-bold', m.cls)}>{m.v}</p>
          </div>
        ))}
      </div>
    </button>
  )
}

const contractMd = (iso: string | null): string =>
  iso ? `${iso.slice(5).replace('-', '/')} 계약` : ''

function RecentRow({ t }: { t: RecentTransaction }) {
  const price = priceLabel(t)
  return (
    <li
      className={cx(
        'rounded-card border bg-surface px-4 py-3',
        isNew(t) ? 'border-lime/30' : 'border-line-card',
      )}
    >
      {/* 앱: 배지 + 메타 라인 + 가격 */}
      <div className="flex items-center gap-3 lg:hidden">
        <TagBadge color={TRADE_COLOR[t.tradeType] ?? 'var(--color-muted)'} className="shrink-0">
          {TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType}
        </TagBadge>
        <span className="min-w-0 flex-1 truncate text-xs text-faint">
          {[t.areaM2 != null ? `${t.areaM2}㎡` : null, t.floor != null ? `${t.floor}층` : null, contractMd(t.contractDate)]
            .filter(Boolean)
            .join(' · ')}
        </span>
        {isNew(t) && <TagBadge color="var(--color-lime)">NEW</TagBadge>}
        {price && <span className="shrink-0 font-mono text-sm font-extrabold text-ink">{price}</span>}
      </div>

      {/* 웹: 컬럼 정렬 그리드 (유형 | 전용 | 층 | 가격 | 계약일) */}
      <div className="hidden items-center gap-3 lg:grid lg:grid-cols-[92px_1fr_64px_minmax(96px,auto)_92px]">
        <span className="flex items-center gap-2">
          <TagBadge color={TRADE_COLOR[t.tradeType] ?? 'var(--color-muted)'}>
            {TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType}
          </TagBadge>
          {isNew(t) && <TagBadge color="var(--color-lime)">NEW</TagBadge>}
        </span>
        <span className="text-right font-mono text-xs text-muted">{t.areaM2 != null ? `${t.areaM2}㎡` : '—'}</span>
        <span className="text-right font-mono text-xs text-muted">{t.floor != null ? `${t.floor}층` : '—'}</span>
        <span className="text-right font-mono text-sm font-extrabold text-ink">{price ?? '—'}</span>
        <span className="text-right font-mono text-[11px] text-faint">{contractMd(t.contractDate)}</span>
      </div>
    </li>
  )
}
