import { useEffect, useMemo, useState } from 'react'
import { Bar, BarChart, Cell, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { Gauge, Thermometer } from 'lucide-react'
import { EmptyState, ErrorState, LoadingSwitch, Skeleton, TagBadge, Toggle, cx } from '../components/ui'
import { useHousePriceOutlook, usePreferences, useSavePreferences, useSelfIndex } from '../lib/hooks'
import type { SelfIndex } from '../lib/types'

// CSI 게이지 표시 범위 (W7: 70 비관 ~ 130 낙관)
const CSI_MIN = 70
const CSI_MAX = 130
const csiPct = (v: number) =>
  `${(Math.max(0, Math.min(1, (v - CSI_MIN) / (CSI_MAX - CSI_MIN))) * 100).toFixed(1)}%`

// 온도 게이지 범위 (0 냉각 ~ 100 과열, 50 평년)
const tempPct = (v: number) => `${Math.max(0, Math.min(100, v)).toFixed(1)}%`

const BAND_COLOR: Record<string, string> = {
  과열: 'var(--color-down)',
  온기: 'var(--color-warn)',
  안정: 'var(--color-up)',
  냉각: 'var(--color-gauge-buy)',
}

type Tab = 'CSI' | 'MARKET_TEMP' | 'JEONSE_TEMP'
type IndexRegion = 'SEOUL' | 'GYEONGGI'
const TABS: { key: Tab; label: string }[] = [
  { key: 'CSI', label: '집값 전망 심리' },
  { key: 'MARKET_TEMP', label: '집별 시장온도' },
  { key: 'JEONSE_TEMP', label: '전세 온도' },
]
const REGIONS: { code: IndexRegion; label: string }[] = [
  { code: 'SEOUL', label: '서울' },
  { code: 'GYEONGGI', label: '경기' },
]
const REGION_LABELS: Record<IndexRegion, string> = { SEOUL: '서울', GYEONGGI: '경기' }

/** W7/M8 심리·온도 지수 — 집값전망 CSI(월간) + 자체 시장온도/전세온도(주간, Y1/RG4). */
export default function MarketOutlook() {
  const [tab, setTab] = useState<Tab>('CSI')
  const { data: prefs } = usePreferences()
  const preferredRegion = useMemo<IndexRegion>(
    () => (prefs?.watchRegions.some((r) => r.sidoName === '경기') ? 'GYEONGGI' : 'SEOUL'),
    [prefs],
  )
  const [region, setRegionState] = useState<IndexRegion>('SEOUL')
  const [regionTouched, setRegionTouched] = useState(false)
  const activeTab = TABS.find((t) => t.key === tab) ?? TABS[0]

  useEffect(() => {
    if (!regionTouched) setRegionState(preferredRegion)
  }, [preferredRegion, regionTouched])

  const setRegion = (next: IndexRegion) => {
    setRegionTouched(true)
    setRegionState(next)
  }

  return (
    <div className="flex flex-col gap-4">
      <header>
        <p className="mb-1 font-mono text-[11px] font-bold tracking-[0.08em] text-lime">
          {tab === 'CSI' ? `HOUSE_PRICE_OUTLOOK · ${region} CSI` : `${tab} · region=${region}`}
        </p>
        <h1 className="text-[22px] font-extrabold tracking-tight">{activeTab.label}</h1>
        <p className="mt-1 text-[13px] leading-relaxed text-muted">
          {tab === 'CSI'
            ? '1년 후 집값 전망에 대한 소비자 심리. 100보다 크면 오른다는 응답 우위입니다.'
            : '실거래 흐름을 재가공한 집별 참고 지표. 50은 평년, 높을수록 온기가 강합니다.'}
        </p>
      </header>

      <div className="flex gap-2 overflow-x-auto pb-0.5">
        {TABS.map((t) => (
          <button
            key={t.key}
            type="button"
            onClick={() => setTab(t.key)}
            className={cx(
              'flex shrink-0 items-center gap-1.5 rounded-btn px-3.5 py-[7px] text-[13px] transition',
              tab === t.key
                ? 'bg-lime-tint font-extrabold text-lime'
                : 'border border-line-input bg-surface-2 font-bold text-faint hover:bg-surface-3',
            )}
          >
            {t.label}
          </button>
        ))}
      </div>

      <RegionSegment value={region} onChange={setRegion} />

      {tab === 'CSI' ? (
        <HousePriceSection region={region} />
      ) : (
        <TempSection indexCode={tab} region={region} onShowJeonse={() => setTab('JEONSE_TEMP')} />
      )}
    </div>
  )
}

/** Y1/W7 기간 토글 — CSI 1년|3년 · 온도 12주|1년 */
function RangeSegment<T extends string>({ options, value, onChange }: {
  options: { v: T; label: string }[]
  value: T
  onChange: (v: T) => void
}) {
  return (
    <div className="inline-flex rounded-btn bg-surface-2 p-0.5">
      {options.map((o) => (
        <button
          key={o.v}
          type="button"
          onClick={() => onChange(o.v)}
          className={cx(
            'rounded-lg px-3 py-1 text-xs font-bold transition',
            value === o.v ? 'bg-lime text-on-lime' : 'text-faint hover:text-muted',
          )}
        >
          {o.label}
        </button>
      ))}
    </div>
  )
}

function fmtCollected(iso: string | null | undefined): string | null {
  if (!iso) return null
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return null
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  return d.toDateString() === new Date().toDateString()
    ? `오늘 ${hm}`
    : `${d.getMonth() + 1}/${d.getDate()} ${hm}`
}

function RegionSegment({ value, onChange }: { value: IndexRegion; onChange: (next: IndexRegion) => void }) {
  return (
    <div className="inline-flex w-fit rounded-inner border border-line-input bg-surface-2 p-0.5">
      {REGIONS.map((r) => (
        <button
          key={r.code}
          type="button"
          onClick={() => onChange(r.code)}
          className={cx(
            'rounded-[8px] px-4 py-1.5 text-[13px] transition',
            value === r.code ? 'bg-lime font-extrabold text-on-lime' : 'font-bold text-faint hover:text-muted',
          )}
        >
          {r.label}
        </button>
      ))}
    </div>
  )
}

function HousePriceSection({ region }: { region: IndexRegion }) {
  const { data, isLoading, isError, refetch } = useHousePriceOutlook(region)
  const [months, setMonths] = useState<'12' | '36'>('12')

  if (isLoading) {
    return <LoadingSwitch skeleton={<Skeleton className="h-[320px] max-w-2xl rounded-card" />} />
  }
  if (isError || !data) {
    if (region === 'GYEONGGI') {
      return (
        <EmptyState
          icon={<Gauge />}
          title="경기 CSI는 아직 준비 중이에요"
          description="서울 CSI는 계속 볼 수 있고, 집별 시장온도·전세온도는 경기 지역도 선택할 수 있어요."
        />
      )
    }
    return <ErrorState icon={<Gauge />} title="지표를 불러오지 못했어요" onRetry={() => refetch()} />
  }
  if (region === 'GYEONGGI' && data.region !== REGION_LABELS[region]) {
    return (
      <EmptyState
        icon={<Gauge />}
        title="경기 CSI는 아직 준비 중이에요"
        description="서울 CSI는 계속 볼 수 있고, 집별 시장온도·전세온도는 경기 지역도 선택할 수 있어요."
      />
    )
  }

  const change = data.current.changeFromPrevMonth
  const up = change == null || change >= 0
  const history = data.history.slice(-Number(months))

  return (
    <>
      <section className="max-w-2xl rounded-card border border-lime/25 bg-surface p-5">
        <div className="flex items-center justify-between">
          <span className="text-base font-extrabold">{data.name} · {data.region || REGION_LABELS[region]}</span>
          <TagBadge color={up ? 'var(--color-up)' : 'var(--color-down)'}>{data.current.band}</TagBadge>
        </div>
        <p className="mt-1 font-mono text-[11px] text-faint">{data.current.baseMonth} 기준</p>

        <div className="mt-4 flex items-end justify-between">
          <span className="font-mono text-[52px] font-bold leading-none text-lime">{data.current.value}</span>
          {change != null && (
            <span className={cx('font-mono text-xs font-bold', up ? 'text-up' : 'text-down')}>
              {up ? '▲' : '▼'}{Math.abs(change)} 전월 대비
            </span>
          )}
        </div>

        <div
          className="relative mt-6 h-2.5 rounded-full"
          style={{
            background:
              'linear-gradient(90deg, var(--color-down), var(--color-track) 46%, var(--color-track) 54%, var(--color-up))',
          }}
        >
          <span className="absolute -bottom-1 -top-1 w-0.5 bg-white/25" style={{ left: csiPct(100) }} />
          <span
            className="absolute top-1/2 h-[18px] w-[18px] -translate-x-1/2 -translate-y-1/2 rounded-full border-[3px] border-surface bg-lime"
            style={{ left: csiPct(data.current.value) }}
          />
        </div>
        <div className="mt-2 flex justify-between font-mono text-[10px] font-medium text-faint">
          <span>{CSI_MIN} 비관</span>
          <span>100</span>
          <span>{CSI_MAX} 낙관</span>
        </div>

        <div className="mt-5 flex justify-end">
          <RangeSegment
            options={[{ v: '12', label: '1년' }, { v: '36', label: '3년' }]}
            value={months}
            onChange={setMonths}
          />
        </div>
        <IndexBarChart
          data={history.map((h) => ({ label: h.baseMonth, value: h.value }))}
          domain={[CSI_MIN, CSI_MAX]}
          refLine={100}
          tickFormatter={(v) => v.slice(2).replace('-', '.')}
        />

        <div className="mt-3 flex items-center justify-between border-t border-line pt-3">
          <span className="text-[11px] text-faint">
            {data.source.name} · {data.source.provider} · 매월 하순 갱신
            {fmtCollected(data.source.lastCollectedAt) && ` · 마지막 수집 ${fmtCollected(data.source.lastCollectedAt)}`}
          </span>
          <OutlookAlertToggle />
        </div>
      </section>

      <p className="max-w-2xl text-xs leading-relaxed text-faint">ⓘ {data.disclaimer}</p>
    </>
  )
}

function TempSection({ indexCode, region, onShowJeonse }: {
  indexCode: 'MARKET_TEMP' | 'JEONSE_TEMP'
  region: IndexRegion
  onShowJeonse: () => void
}) {
  const [range, setRange] = useState<'12w' | '1y'>('12w')
  const { data, isLoading, isError } = useSelfIndex(indexCode, region, range)

  return (
    <div className="flex max-w-2xl flex-col gap-4">
      {isLoading && <Skeleton className="h-[320px] rounded-card" />}
      {isError && (
        <EmptyState
          icon={<Thermometer />}
          title="아직 산출된 지수가 없어요"
          description="시장온도·전세온도는 매주 월요일 실거래를 반영해 갱신됩니다. 첫 산출 후 표시돼요."
        />
      )}
      {data && <TempCard data={data} range={range} onRangeChange={setRange} />}
      {data && indexCode === 'MARKET_TEMP' && (
        <button
          type="button"
          onClick={onShowJeonse}
          className="flex items-center justify-between rounded-card border border-line-card bg-surface px-4 py-3.5 text-left transition hover:bg-surface-2"
        >
          <span className="text-[13px] font-bold text-ink">전세 온도도 확인해 보세요</span>
          <span className="text-xs font-bold text-lime">탭에서 상세 보기 →</span>
        </button>
      )}
    </div>
  )
}

/** Y1 구성 표기 — 실제 산출 가중치(temperature.py) 기준 */
const COMPOSITION: Record<string, string> = {
  MARKET_TEMP: '구성: 거래량 모멘텀 50% · 가격 모멘텀 50% · 매주 월요일 산출',
  JEONSE_TEMP: '구성: 전세가율 50% · 전세 거래량 모멘텀 50% · 매주 월요일 산출',
}

function TempCard({ data, range, onRangeChange }: {
  data: SelfIndex
  range: '12w' | '1y'
  onRangeChange: (r: '12w' | '1y') => void
}) {
  const change = data.current.changeFromPrevWeek
  const up = change == null || change >= 0
  const history = data.history
  const bandColor = BAND_COLOR[data.current.band] ?? 'var(--color-muted)'

  return (
    <>
      <section className="rounded-card border border-lime/25 bg-surface p-5">
        <p className="mb-3 font-mono text-[11px] font-bold tracking-[0.08em] text-lime">
          {data.indexCode} · {data.region} · 집별 자체 산출
        </p>
        <div className="flex items-center justify-between">
          <span className="text-base font-extrabold">
            {data.name} · {data.regionName}
          </span>
          <TagBadge color={bandColor}>{data.current.band}</TagBadge>
        </div>

        <div className="mt-4 flex items-end justify-between">
          <span className="font-mono text-[52px] font-bold leading-none text-lime">{data.current.value}</span>
          {change != null && (
            <span className={cx('font-mono text-xs font-bold', up ? 'text-up' : 'text-down')}>
              {up ? '▲' : '▼'}{Math.abs(change)} 전주 대비
            </span>
          )}
        </div>

        {/* 온도 게이지 — 냉각 ↔ 과열, 50 평년, 커서 lime */}
        <div
          className="relative mt-6 h-2.5 rounded-full"
          style={{
            background:
              'linear-gradient(90deg, var(--color-gauge-buy), var(--color-track) 46%, var(--color-track) 54%, var(--color-down))',
          }}
        >
          <span className="absolute -bottom-1 -top-1 w-0.5 bg-white/25" style={{ left: tempPct(50) }} />
          <span
            className="absolute top-1/2 h-[18px] w-[18px] -translate-x-1/2 -translate-y-1/2 rounded-full border-[3px] border-surface bg-lime"
            style={{ left: tempPct(data.current.value) }}
          />
        </div>
        <div className="mt-2 flex justify-between font-mono text-[10px] font-medium text-faint">
          <span>0 냉각</span>
          <span>50 평년</span>
          <span>100 과열</span>
        </div>

        <div className="mt-5 flex justify-end">
          <RangeSegment
            options={[{ v: '12w', label: '12주' }, { v: '1y', label: '1년' }]}
            value={range}
            onChange={onRangeChange}
          />
        </div>
        <IndexBarChart
          data={history.map((h) => ({ label: h.periodStart, value: h.value }))}
          domain={[0, 100]}
          refLine={50}
          tickFormatter={fmtWeek}
        />
        <p className="mt-3 border-t border-line pt-3 text-[11px] text-faint">
          {COMPOSITION[data.indexCode] ?? ''}
        </p>
      </section>

      <p className="text-xs leading-relaxed text-faint">ⓘ {data.disclaimer}</p>
    </>
  )
}

function fmtWeek(iso: string): string {
  const m = /-(\d{2})-(\d{2})$/.exec(iso)
  return m ? `${Number(m[1])}/${Number(m[2])}` : iso
}

function IndexBarChart({
  data,
  domain,
  refLine,
  tickFormatter,
}: {
  data: { label: string; value: number }[]
  domain: [number, number]
  refLine: number
  tickFormatter: (v: string) => string
}) {
  return (
    <div className="mt-6 h-44 min-w-0">
      <ResponsiveContainer width="100%" height="100%" initialDimension={{ width: 320, height: 176 }}>
        <BarChart data={data} margin={{ top: 8, right: 8, bottom: 0, left: -16 }}>
          <XAxis
            dataKey="label"
            tick={{ fontSize: 10, fill: 'var(--color-muted)' }}
            stroke="rgba(255,255,255,0.1)"
            tickFormatter={tickFormatter}
          />
          <YAxis
            tick={{ fontSize: 10, fill: 'var(--color-muted)' }}
            stroke="rgba(255,255,255,0.1)"
            domain={domain}
          />
          <ReferenceLine y={refLine} stroke="rgba(255,255,255,0.14)" strokeDasharray="4 4" />
          <Tooltip
            cursor={{ fill: 'rgba(255,255,255,0.04)' }}
            contentStyle={{
              background: 'var(--color-float)',
              border: '1px solid rgba(255,255,255,0.12)',
              borderRadius: 10,
              fontSize: 12,
            }}
            labelStyle={{ color: 'var(--color-muted)' }}
            labelFormatter={(v) => tickFormatter(String(v))}
          />
          <Bar dataKey="value" radius={[4, 4, 0, 0]}>
            {data.map((d, i) => (
              <Cell key={d.label} fill={i === data.length - 1 ? 'var(--color-lime)' : 'var(--color-track)'} />
            ))}
          </Bar>
        </BarChart>
      </ResponsiveContainer>
    </div>
  )
}

function OutlookAlertToggle() {
  const { data: prefs } = usePreferences()
  const save = useSavePreferences()
  if (!prefs) return null
  const on = prefs.interestTypes.includes('HOUSE_PRICE_OUTLOOK')
  const toggle = (v: boolean) =>
    save.mutate({
      alertLevel: prefs.alertLevel,
      interestTypes: v
        ? [...prefs.interestTypes, 'HOUSE_PRICE_OUTLOOK']
        : prefs.interestTypes.filter((t) => t !== 'HOUSE_PRICE_OUTLOOK'),
      watchRegions: prefs.watchRegions.map((w) => ({ guName: w.guName, bjdCode: w.bjdCode })),
      txAlertOptin: prefs.txAlertOptin,
      dailyDigestEnabled: prefs.dailyDigestEnabled,
      dailyDigestTime: prefs.dailyDigestTime,
      dndStart: prefs.dndStart,
      dndEnd: prefs.dndEnd,
    })
  return (
    <label className="flex items-center gap-2 text-xs font-bold text-muted">
      <span className="flex flex-col items-end">
        갱신 알림
        <span className="text-[10px] font-medium text-faint">매월 지수 발표 시 알려드려요</span>
      </span>
      <Toggle checked={on} onChange={toggle} disabled={save.isPending} aria-label="집값전망 갱신 알림" />
    </label>
  )
}
