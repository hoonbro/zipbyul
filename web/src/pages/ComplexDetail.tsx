import { useMemo, useState } from 'react'
import { Building2, ChevronLeft, Star } from 'lucide-react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { Bar, BarChart, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { ErrorState, FilterChip, LoadingSwitch, Skeleton, TagBadge, cx } from '../components/ui'
import { TRADE_TYPE_LABELS } from '../lib/constants'
import {
  useAddWatchComplex,
  useComplexDetail,
  useRemoveWatchComplex,
  useWatchComplexes,
} from '../lib/hooks'
import type { RecentTransaction } from '../lib/types'

const BAND_ORDER = ['~20평', '20평대', '30평대', '40평대+']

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

  const summary = data.bandSummary.find((b) => b.areaBand === activeBand)
  const trend = data.saleTrend.filter((p) => p.areaBand === activeBand)
  const recent = activeBand
    ? data.recentTransactions.filter((t) => bandOf(t.areaM2) === activeBand)
    : data.recentTransactions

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
            {` · 최근 6개월 거래 ${data.recentTransactionCount}건`}
          </p>
        </div>
        <WatchToggle guName={data.guName} complexNorm={data.complexNorm} displayName={data.displayName} />
      </header>

      {bands.length > 0 && (
        <div className="flex flex-wrap gap-2">
          {bands.map((b) => (
            <FilterChip key={b} selected={activeBand === b} onClick={() => setBand(b)}>
              {b}
            </FilterChip>
          ))}
        </div>
      )}

      <div className="flex flex-col gap-5 lg:grid lg:grid-cols-2 lg:items-start">
        {/* 평형대 요약 */}
        <section className="grid grid-cols-2 gap-2.5">
          <SummaryCard k="최근 매매 중위" v={formatEok(summary?.saleMedianManwon ?? null)} cls="text-lime" />
          <SummaryCard k="최근 전세 중위" v={formatEok(summary?.jeonseMedianManwon ?? null)} cls="text-chart-2" />
          <SummaryCard
            k="전세가율"
            v={summary?.jeonseRatio != null ? `${(summary.jeonseRatio * 100).toFixed(0)}%` : '—'}
            cls="text-warn"
          />
          <SummaryCard k="갭 (매매−전세)" v={formatEok(summary?.gapManwon ?? null)} cls="text-ink" />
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
            <div className="h-48">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={trend} margin={{ top: 8, right: 8, bottom: 0, left: -8 }}>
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
                  <Tooltip
                    cursor={{ fill: 'rgba(255,255,255,0.04)' }}
                    contentStyle={{
                      background: 'var(--color-float)',
                      border: '1px solid rgba(255,255,255,0.12)',
                      borderRadius: 10,
                      fontSize: 12,
                    }}
                    labelStyle={{ color: 'var(--color-muted)' }}
                    formatter={(value) => [formatEok(Number(value)), '중위가']}
                  />
                  <Bar dataKey="medianManwon" radius={[4, 4, 0, 0]}>
                    {trend.map((p, i) => (
                      <Cell key={p.month} fill={i === trend.length - 1 ? 'var(--color-lime)' : 'var(--color-track)'} />
                    ))}
                  </Bar>
                </BarChart>
              </ResponsiveContainer>
            </div>
          )}
        </section>
      </div>

      {/* 최근 거래 */}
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
    </div>
  )
}

function bandOf(areaM2: number | null): string | null {
  if (areaM2 == null) return null
  if (areaM2 < 66) return '~20평'
  if (areaM2 < 99) return '20평대'
  if (areaM2 < 132) return '30평대'
  return '40평대+'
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

function SummaryCard({ k, v, cls }: { k: string; v: string; cls: string }) {
  return (
    <div className="rounded-card border border-line-card bg-surface px-4 py-3">
      <p className="text-[10px] font-bold text-faint">{k}</p>
      <p className={cx('mt-1 font-mono text-base font-bold', cls)}>{v}</p>
    </div>
  )
}

function RecentRow({ t }: { t: RecentTransaction }) {
  const price = priceLabel(t)
  return (
    <li className="flex items-center gap-3 rounded-card border border-line-card bg-surface px-4 py-3">
      <TagBadge color={TRADE_COLOR[t.tradeType] ?? 'var(--color-muted)'} className="shrink-0">
        {TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType}
      </TagBadge>
      <div className="min-w-0 flex-1">
        <p className="text-xs text-faint">
          {t.contractDate ?? ''}
          {t.areaM2 != null && ` · ${t.areaM2}㎡`}
          {t.floor != null && ` · ${t.floor}층`}
        </p>
      </div>
      {isNew(t) && <TagBadge color="var(--color-lime)">NEW</TagBadge>}
      {price && <span className="shrink-0 font-mono text-sm font-extrabold text-ink">{price}</span>}
    </li>
  )
}
