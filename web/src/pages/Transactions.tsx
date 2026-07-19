import { useMemo, useState, type ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { ReceiptText, SlidersHorizontal } from 'lucide-react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { ComplexSearch } from '../components/ComplexSearch'
import {
  Button,
  cx,
  EmptyState,
  ErrorState,
  FilterChip,
  Input,
  FilterSection,
  LoadingSwitch,
  RangeSlider,
  SheetShell,
  Skeleton,
  TagBadge,
  Toggle,
} from '../components/ui'
import { SEOUL_GU, TRADE_TYPE_LABELS } from '../lib/constants'
import { deltaLabel } from '../lib/delta'
import {
  usePreferences,
  useRecentTransactions,
  useRegionGroups,
  useRegions,
  useWatchComplexes,
  type RecentTransactionParams,
  type RegionScope,
} from '../lib/hooks'
import type { RecentTransaction, RegionGroupRegion } from '../lib/types'

const PYEONG_TO_M2 = 3.3058

const SCOPES: { value: RegionScope; label: string }[] = [
  { value: 'WATCH', label: '관심지역만' },
  { value: 'SEOUL', label: '서울' },
  { value: 'GYEONGGI', label: '경기' },
  { value: 'ALL', label: '전체' },
]

const FLOOR_BAND_RANGE: Record<string, [number, number]> = {
  저층: [1, 5], 중층: [6, 15], 고층: [16, 99],
}

const AREA_QUICK = [
  { label: '전체', lo: 0, hi: 60 },
  { label: '~10평', lo: 0, hi: 10 },
  { label: '10평대', lo: 10, hi: 20 },
  { label: '20평대', lo: 20, hi: 30 },
  { label: '30평대', lo: 30, hi: 40 },
  { label: '40평+', lo: 40, hi: 60 },
]

const BUILT_PRESETS = [
  { label: '전체', v: null as number | null },
  { label: '5년이내', v: 5 },
  { label: '10년이내', v: 10 },
  { label: '15년이내', v: 15 },
  { label: '20년이내', v: 20 },
]

const QUICK_TYPES = [
  { label: '전체', value: '' },
  { label: '매매', value: 'SALE' },
  { label: '전세', value: 'JEONSE' },
  { label: '월세', value: 'MONTHLY' },
  { label: '분양권', value: 'PRESALE' },
]

const FILTER_TYPES = QUICK_TYPES

const PROPERTY_TYPES = [
  { label: '아파트', value: 'APARTMENT' },
  { label: '오피스텔', value: 'OFFICETEL' },
  { label: '연립·다세대', value: 'MULTI_FAMILY' },
] as const

const HOUSEHOLD_COUNT_SLIDER_MAX = 5_000
const HOUSEHOLD_COUNT_SLIDER_STEP = 50

/** F2/F5 계약 시점 프리셋 */
const CONTRACT_PRESETS = [
  { label: '1개월', v: 1 },
  { label: '3개월', v: 3 },
  { label: '6개월', v: 6 },
  { label: '12개월', v: 12 },
  { label: '전체', v: null as number | null },
]

const TRADE_COLOR: Record<string, string> = {
  SALE: 'var(--color-lime)',
  JEONSE: 'var(--color-chart-2)',
  MONTHLY: 'var(--color-live)',
  PRESALE: 'var(--color-news-policy)',
}

interface TxFilters {
  scope: RegionScope
  bjdCodes: string[]
  gu: string
  dong: string
  tradeType: string
  propertyTypes: ('APARTMENT' | 'OFFICETEL' | 'MULTI_FAMILY')[]
  householdCountMin: number | null
  householdCountMax: number | null
  eokMin: number
  eokMax: number
  pyeongMin: number
  pyeongMax: number
  areaUnit: 'pyeong' | 'sqm'
  floorBands: string[]
  builtPreset: number | null
  yearMin: string
  yearMax: string
  contractPreset: number | null
  dateFrom: string
  dateTo: string
  recentDays: number | null
  rentMin: number
  rentMax: number
  sortConverted: boolean
}

const EMPTY: TxFilters = {
  scope: 'WATCH', bjdCodes: [],
  gu: '', dong: '', tradeType: '',
  propertyTypes: [], householdCountMin: null, householdCountMax: null,
  eokMin: 0, eokMax: 50,
  pyeongMin: 0, pyeongMax: 60,
  areaUnit: 'pyeong',
  floorBands: [],
  builtPreset: null, yearMin: '', yearMax: '',
  contractPreset: null, dateFrom: '', dateTo: '',
  recentDays: null,
  rentMin: 0, rentMax: 300, sortConverted: false,
}

function toParams(f: TxFilters): RecentTransactionParams {
  const areaMin = f.pyeongMin > 0 ? +(f.pyeongMin * PYEONG_TO_M2).toFixed(2) : undefined
  const areaMax = f.pyeongMax < 60 ? +(f.pyeongMax * PYEONG_TO_M2).toFixed(2) : undefined
  const priceMin = f.eokMin > 0 ? Math.round(f.eokMin * 10000) : undefined
  const priceMax = f.eokMax < 50 ? Math.round(f.eokMax * 10000) : undefined

  let floorMin: number | undefined
  let floorMax: number | undefined
  if (f.floorBands.length > 0) {
    const ranges = f.floorBands.map((b) => FLOOR_BAND_RANGE[b])
    floorMin = Math.min(...ranges.map((r) => r[0]))
    floorMax = Math.max(...ranges.map((r) => r[1]))
  }

  let buildYearMin: number | undefined
  let buildYearMax: number | undefined
  if (f.builtPreset != null) {
    buildYearMin = new Date().getFullYear() - f.builtPreset
  } else {
    buildYearMin = f.yearMin ? Number(f.yearMin) : undefined
    buildYearMax = f.yearMax ? Number(f.yearMax) : undefined
  }

  // 계약 시점 프리셋(F2/F5 1/3/6/12개월) — 직접 입력이 없을 때만
  let contractFrom = f.dateFrom || undefined
  if (!contractFrom && f.contractPreset != null) {
    const d = new Date()
    d.setMonth(d.getMonth() - f.contractPreset)
    contractFrom = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
  }

  const monthly = f.tradeType === 'MONTHLY'
  return {
    bjdCodes: f.bjdCodes.length > 0 ? f.bjdCodes : undefined,
    region: f.bjdCodes.length > 0 ? undefined : f.gu || undefined,
    scope: f.bjdCodes.length > 0 || f.gu ? undefined : f.scope,
    dong: f.bjdCodes.length > 0 ? undefined : f.gu ? f.dong || undefined : undefined,
    tradeType: f.tradeType || undefined,
    propertyTypes: f.propertyTypes.length > 0 ? f.propertyTypes : undefined,
    householdCountMin: f.householdCountMin ?? undefined,
    householdCountMax: f.householdCountMax ?? undefined,
    areaMin, areaMax, priceMin, priceMax,
    floorMin, floorMax, buildYearMin, buildYearMax,
    contractFrom,
    contractTo: f.dateTo || undefined,
    recentDays: f.recentDays ?? undefined,
    rentMin: monthly && f.rentMin > 0 ? f.rentMin : undefined,
    rentMax: monthly && f.rentMax < 300 ? f.rentMax : undefined,
    sortConverted: monthly && f.sortConverted ? true : undefined,
  }
}

interface ActiveChip { label: string; clear: () => void }

function computeActiveChips(f: TxFilters, set: (p: Partial<TxFilters>) => void): ActiveChip[] {
  const out: ActiveChip[] = []
  // gu·dong 은 상단 지역범위(scope) 행의 ✕ 칩으로 표시하므로 여기서는 제외
  for (const propertyType of f.propertyTypes) {
    out.push({
      label: PROPERTY_TYPES.find((type) => type.value === propertyType)?.label ?? propertyType,
      clear: () => set({
        propertyTypes: f.propertyTypes.filter((type) => type !== propertyType),
        ...(propertyType === 'APARTMENT'
          ? { householdCountMin: null, householdCountMax: null }
          : {}),
      }),
    })
  }
  if (f.householdCountMin != null || f.householdCountMax != null) {
    const min = f.householdCountMin
    const max = f.householdCountMax
    out.push({
      label: min != null && max != null
        ? `${min.toLocaleString()}~${max.toLocaleString()}세대`
        : min != null
          ? `${min.toLocaleString()}세대 이상`
          : `${max!.toLocaleString()}세대 이하`,
      clear: () => set({ householdCountMin: null, householdCountMax: null }),
    })
  }
  if (f.eokMin > 0 || f.eokMax < 50) out.push({
    label: `${f.eokMin > 0 ? fmtEok(f.eokMin) : ''}~${f.eokMax < 50 ? fmtEok(f.eokMax) : ''}억`,
    clear: () => set({ eokMin: 0, eokMax: 50 }),
  })
  if (f.pyeongMin > 0 || f.pyeongMax < 60) {
    const conv = (v: number) => f.areaUnit === 'sqm' ? `${Math.round(v * PYEONG_TO_M2)}㎡` : `${v}평`
    out.push({
      label: `${f.pyeongMin > 0 ? conv(f.pyeongMin) : ''}~${f.pyeongMax < 60 ? conv(f.pyeongMax) : ''}`,
      clear: () => set({ pyeongMin: 0, pyeongMax: 60 }),
    })
  }
  if (f.floorBands.length) out.push({ label: f.floorBands.join('·'), clear: () => set({ floorBands: [] }) })
  if (f.builtPreset != null) out.push({ label: `${f.builtPreset}년이내`, clear: () => set({ builtPreset: null }) })
  else if (f.yearMin || f.yearMax) out.push({ label: `준공 ${f.yearMin || ''}~${f.yearMax || ''}`, clear: () => set({ yearMin: '', yearMax: '' }) })
  if (f.dateFrom || f.dateTo) out.push({ label: `계약 ${f.dateFrom || '…'}~${f.dateTo || '…'}`, clear: () => set({ dateFrom: '', dateTo: '' }) })
  else if (f.contractPreset != null) out.push({ label: `계약 ${f.contractPreset}개월`, clear: () => set({ contractPreset: null }) })
  if (f.recentDays != null) out.push({ label: `최근 ${f.recentDays}일 등록`, clear: () => set({ recentDays: null }) })
  if (f.tradeType === 'MONTHLY') {
    if (f.rentMin > 0 || f.rentMax < 300) out.push({
      label: `월세 ${f.rentMin > 0 ? f.rentMin : ''}~${f.rentMax < 300 ? f.rentMax : ''}만`,
      clear: () => set({ rentMin: 0, rentMax: 300 }),
    })
    if (f.sortConverted) out.push({ label: '환산 정렬', clear: () => set({ sortConverted: false }) })
  }
  return out
}

function initialFilters(searchParams: URLSearchParams): TxFilters {
  const recentDays = Number(searchParams.get('recentDays'))
  return {
    ...EMPTY,
    scope: (searchParams.get('scope') as RegionScope) || 'WATCH',
    bjdCodes: searchParams.getAll('bjdCodes'),
    gu: searchParams.get('region') || '',
    dong: searchParams.get('dong') || '',
    tradeType: searchParams.get('tradeType') || '',
    propertyTypes: searchParams.getAll('propertyTypes')
      .filter((type): type is TxFilters['propertyTypes'][number] =>
        PROPERTY_TYPES.some((item) => item.value === type),
      ),
    householdCountMin: searchParams.get('householdCountMin')
      ? Number(searchParams.get('householdCountMin'))
      : null,
    householdCountMax: searchParams.get('householdCountMax')
      ? Number(searchParams.get('householdCountMax'))
      : null,
    recentDays: Number.isFinite(recentDays) && recentDays > 0 ? recentDays : null,
  }
}

const fmtEok = (v: number) => (Number.isInteger(v) ? String(v) : v.toFixed(1))

type RegionMeta = RegionGroupRegion & { sidoCode: string; sidoName: string }

function formatManwon(manwon: number): string {
  if (manwon < 10000) return `${manwon.toLocaleString()}만`
  const eok = Math.floor(manwon / 10000)
  const rest = manwon % 10000
  return rest === 0 ? `${eok}억` : `${eok}억 ${rest.toLocaleString()}만`
}

/** W5/M6 실거래 — 유형 퀵칩 + 필터 시트(F2/F5) + 목록 + T1 상세 시트. */
export default function Transactions() {
  const [searchParams] = useSearchParams()
  const prefs = usePreferences()
  const [filters, setFilters] = useState<TxFilters>(() => initialFilters(searchParams))
  const [filterOpen, setFilterOpen] = useState(false)
  const [searchOpen, setSearchOpen] = useState(false)
  const [selected, setSelected] = useState<RecentTransaction | null>(null)

  const set = (patch: Partial<TxFilters>) => setFilters((f) => ({ ...f, ...patch }))
  const tx = useRecentTransactions(toParams(filters))
  const watched = useWatchComplexes()
  const regionGroups = useRegionGroups()
  const watchRegions = useMemo(() => prefs.data?.watchRegions ?? [], [prefs.data])
  const watchGus = useMemo(() => [...new Set(watchRegions.map((r) => r.guName))], [watchRegions])
  const regionMetaByGu = useMemo(() => {
    const map = new Map<string, RegionMeta>()
    for (const s of regionGroups.data?.sidos ?? []) {
      for (const r of s.regions) map.set(r.guName, { ...r, sidoCode: s.sidoCode, sidoName: s.sidoName })
    }
    return map
  }, [regionGroups.data])
  const regionMetaByCode = useMemo(() => {
    const map = new Map<string, RegionMeta>()
    for (const r of regionMetaByGu.values()) map.set(r.bjdCode, r)
    return map
  }, [regionMetaByGu])
  const guOptions = useMemo(() => {
    const grouped = [...regionMetaByGu.values()].map((r) => r.guName)
    if (grouped.length > 0) return grouped
    return watchGus.length > 0 ? watchGus : [...SEOUL_GU]
  }, [regionMetaByGu, watchGus])
  const activeChips = computeActiveChips(filters, set)

  return (
    <div className="flex flex-col gap-4">
      <h1 className="text-[22px] font-extrabold tracking-tight">실거래</h1>

      {/* RG5/RG6 지역 선택 + 유형 퀵칩 + 필터 버튼 — 긴 목록에서도 모바일 상단에 유지 */}
      <div className="sticky top-0 z-20 -mx-[18px] flex items-center gap-2 bg-bg/95 px-[18px] py-2 backdrop-blur-md lg:static lg:mx-0 lg:bg-transparent lg:px-0 lg:py-0 lg:backdrop-blur-none">
        <div className="flex flex-1 gap-1.5 overflow-x-auto [scrollbar-width:none]">
          <TxRegionSelector
            filters={filters}
            onChange={(patch) => set(patch)}
            watchRegions={watchRegions}
            regionMetaByGu={regionMetaByGu}
            regionMetaByCode={regionMetaByCode}
          />
          <div className="my-auto h-5 w-px shrink-0 bg-line" />
          {QUICK_TYPES.map(({ label, value }) => (
            <FilterChip
              key={value}
              selected={filters.tradeType === value}
              onClick={() => set({ tradeType: value })}
              className="shrink-0"
            >
              {label}
            </FilterChip>
          ))}
        </div>
        <button
          type="button"
          onClick={() => setFilterOpen(true)}
          className="flex h-11 shrink-0 items-center gap-1.5 rounded-btn border border-line-input bg-surface-2 px-3.5 text-[13px] font-bold text-ink transition hover:bg-surface-3 lg:h-10"
        >
          <SlidersHorizontal size={15} strokeWidth={2} />
          필터
          {activeChips.length > 0 && (
            <span className="flex h-[17px] min-w-[17px] items-center justify-center rounded-full bg-lime px-1 font-mono text-[11px] font-bold text-on-lime">
              {activeChips.length}
            </span>
          )}
        </button>
      </div>

      <button
        type="button"
        onClick={() => setSearchOpen(true)}
        className="flex h-11 w-full items-center justify-between rounded-inner border border-line-input bg-surface px-3.5 text-left text-sm font-bold text-muted transition active:bg-surface-2 lg:hidden"
      >
        단지명 검색
        <span className="text-lime">⌕</span>
      </button>

      {/* 활성 필터칩 (개별 ✕ 삭제) */}
      {activeChips.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          {activeChips.map((c) => (
            <button
              key={c.label}
              type="button"
              onClick={c.clear}
              className="inline-flex items-center gap-1.5 rounded-full border border-lime/35 bg-lime-tint px-3 py-1.5 text-xs font-bold text-lime"
            >
              {c.label} <span className="opacity-70">✕</span>
            </button>
          ))}
          <button
            type="button"
            onClick={() => setFilters(EMPTY)}
            className="px-2 py-1 text-xs font-bold text-faint underline underline-offset-2"
          >
            초기화
          </button>
        </div>
      )}

      <div className="flex flex-col gap-5 lg:grid lg:grid-cols-[1fr_360px] lg:items-start lg:gap-7">
        <div className="flex min-w-0 flex-col gap-4">
          {/* S3 스켈레톤 */}
          {tx.isLoading && (
            <LoadingSwitch
              skeleton={
                <div className="flex flex-col gap-2">
                  <Skeleton className="h-16 rounded-card" />
                  <Skeleton className="h-16 rounded-card" />
                  <Skeleton className="h-16 rounded-card" />
                  <Skeleton className="h-16 rounded-card" />
                  <Skeleton className="h-16 rounded-card" />
                </div>
              }
            />
          )}

          {tx.isError && (
            <ErrorState icon={<ReceiptText />} title="실거래를 불러오지 못했어요" onRetry={() => tx.refetch()} />
          )}

          {tx.data && tx.data.items.length > 0 && (
            <p className="text-[13px] text-faint">
              총 <span className="font-mono font-bold text-ink">{tx.data.totalCount.toLocaleString()}</span>건
              {tx.data.totalCount > tx.data.items.length && (
                <span className="ml-1 text-[11px]">최근 {tx.data.items.length}건 표시</span>
              )}
            </p>
          )}

          {/* E3 빈 상태 */}
          {tx.data && tx.data.items.length === 0 && (
            <EmptyState
              icon={<ReceiptText />}
              title="조건에 맞는 실거래가 없어요"
              description="지역범위를 넓히거나 조건을 조금 풀어 보세요. 새 거래가 등록되면 알림으로 받아볼 수 있어요."
              action={
                <>
                  <Button variant="secondary" onClick={() => setFilters({ ...EMPTY, scope: 'ALL' })}>
                    전체 지역 보기
                  </Button>
                  <NotifyCta />
                </>
              }
            />
          )}

          <ul className="flex flex-col gap-2.5">
            {tx.data?.items.map((t) => (
            <TxRow
              key={t.transactionId}
              t={t}
              sidoName={regionMetaByGu.get(t.regionName)?.sidoName ?? null}
              onClick={() => setSelected(t)}
            />
            ))}
          </ul>

          {tx.data?.notice && <p className="text-xs leading-snug text-faint">ⓘ {tx.data.notice}</p>}
        </div>

        <TxSidebar
          watched={watched.data ?? []}
          loading={watched.isLoading}
          onSearch={() => setSearchOpen(true)}
        />
      </div>

      {selected && (
        <TxDetailSheet
          t={selected}
          sidoName={regionMetaByGu.get(selected.regionName)?.sidoName ?? null}
          onClose={() => setSelected(null)}
        />
      )}
      {searchOpen && <ComplexSearch onClose={() => setSearchOpen(false)} />}
      {filterOpen && (
        <FilterSheet
          initial={filters}
          guOptions={guOptions}
          onApply={(next) => { setFilters(next); setFilterOpen(false) }}
          onClose={() => setFilterOpen(false)}
        />
      )}
    </div>
  )
}

function NotifyCta() {
  const navigate = useNavigate()
  return <Button onClick={() => navigate('/settings')}>새 거래 등록되면 알림 받기</Button>
}

interface WatchRegionOption {
  bjdCode: string
  guName: string
  sidoName: string | null
  transactionCount: number
}

function TxRegionSelector({
  filters,
  onChange,
  watchRegions,
  regionMetaByGu,
  regionMetaByCode,
}: {
  filters: TxFilters
  onChange: (patch: Partial<TxFilters>) => void
  watchRegions: { guName: string; sidoName: string | null }[]
  regionMetaByGu: Map<string, RegionMeta>
  regionMetaByCode: Map<string, RegionMeta>
}) {
  const [open, setOpen] = useState(false)
  const [draftCodes, setDraftCodes] = useState<string[]>([])
  const [draftScope, setDraftScope] = useState<RegionScope | null>(null)

  const watchOptions = useMemo(() => {
    const options: WatchRegionOption[] = []
    for (const r of watchRegions) {
      const meta = regionMetaByGu.get(r.guName)
      const bjdCode = meta?.bjdCode
      if (!bjdCode) continue
      options.push({
        bjdCode,
        guName: r.guName,
        sidoName: r.sidoName ?? meta?.sidoName ?? null,
        transactionCount: meta?.transactionCount ?? 0,
      })
    }
    return options
  }, [regionMetaByGu, watchRegions])

  const scopeCounts = useMemo(() => {
    const counts: Record<RegionScope, number> = { WATCH: 0, SEOUL: 0, GYEONGGI: 0, ALL: 0 }
    for (const r of regionMetaByGu.values()) {
      counts.ALL += r.transactionCount
      if (r.sidoCode === '11') counts.SEOUL += r.transactionCount
      if (r.sidoCode === '41') counts.GYEONGGI += r.transactionCount
    }
    counts.WATCH = watchOptions.reduce((sum, r) => sum + r.transactionCount, 0)
    return counts
  }, [regionMetaByGu, watchOptions])

  const openPicker = () => {
    const currentCodes = filters.bjdCodes.length > 0
      ? filters.bjdCodes
      : filters.scope === 'WATCH'
        ? watchOptions.map((r) => r.bjdCode)
        : filters.gu
          ? [regionMetaByGu.get(filters.gu)?.bjdCode].filter((v): v is string => !!v)
          : []
    setDraftCodes([...new Set(currentCodes)])
    setDraftScope(currentCodes.length > 0 ? null : filters.scope)
    setOpen(true)
  }

  const toggleCode = (code: string) => {
    setDraftScope(null)
    setDraftCodes((prev) => (
      prev.includes(code) ? prev.filter((v) => v !== code) : [...prev, code]
    ))
  }

  const chooseScope = (scope: RegionScope) => {
    setDraftCodes([])
    setDraftScope(scope)
  }

  const apply = () => {
    if (draftCodes.length > 0) {
      onChange({ bjdCodes: draftCodes, scope: 'ALL', gu: '', dong: '' })
    } else {
      onChange({ bjdCodes: [], scope: draftScope ?? 'WATCH', gu: '', dong: '' })
    }
    setOpen(false)
  }

  return (
    <>
      <button
        type="button"
        aria-expanded={open}
        onClick={openPicker}
        className={cx(
          'flex h-11 shrink-0 items-center gap-1.5 rounded-btn border px-3.5 text-[13px] font-bold transition lg:h-10',
          open
            ? 'border-lime/50 bg-surface-2 text-lime'
            : 'border-line-input bg-surface-2 text-ink hover:bg-surface-3',
        )}
      >
        {regionFilterLabel(filters, watchOptions, regionMetaByCode)}
        <span className="text-[10px] text-faint">{open ? '▲' : '▼'}</span>
      </button>

      {open && createPortal(
        <>
          <div className="fixed inset-0 z-50 flex items-end justify-center bg-black/60 lg:hidden" onClick={() => setOpen(false)}>
            <div
              className="max-h-[86vh] w-full overflow-y-auto rounded-t-card border-t border-line-float bg-surface px-5 pb-8 pt-3 [scrollbar-width:none]"
              onClick={(e) => e.stopPropagation()}
            >
              <div className="mx-auto mb-4 h-1 w-10 rounded-full bg-line-float" />
              <TxRegionMenuContent
                draftCodes={draftCodes}
                draftScope={draftScope}
                watchOptions={watchOptions}
                regionMetaByCode={regionMetaByCode}
                scopeCounts={scopeCounts}
                onToggleCode={toggleCode}
                onChooseScope={chooseScope}
                onApply={apply}
              />
            </div>
          </div>

          <div className="fixed inset-0 z-50 hidden bg-black/20 lg:block" onClick={() => setOpen(false)}>
            <div
              className="absolute left-1/2 top-[132px] w-[380px] -translate-x-1/2 overflow-hidden rounded-card border border-line-float bg-surface shadow-[0_24px_70px_rgba(0,0,0,0.55)]"
              onClick={(e) => e.stopPropagation()}
            >
              <TxRegionMenuContent
                compact
                draftCodes={draftCodes}
                draftScope={draftScope}
                watchOptions={watchOptions}
                regionMetaByCode={regionMetaByCode}
                scopeCounts={scopeCounts}
                onToggleCode={toggleCode}
                onChooseScope={chooseScope}
                onApply={apply}
              />
            </div>
          </div>
        </>,
        document.body,
      )}
    </>
  )
}

function TxRegionMenuContent({
  draftCodes,
  draftScope,
  watchOptions,
  regionMetaByCode,
  scopeCounts,
  compact = false,
  onToggleCode,
  onChooseScope,
  onApply,
}: {
  draftCodes: string[]
  draftScope: RegionScope | null
  watchOptions: WatchRegionOption[]
  regionMetaByCode: Map<string, RegionMeta>
  scopeCounts: Record<RegionScope, number>
  compact?: boolean
  onToggleCode: (code: string) => void
  onChooseScope: (scope: RegionScope) => void
  onApply: () => void
}) {
  const draftCount = draftCodes.length > 0
    ? draftCodes.reduce((sum, code) => sum + (regionMetaByCode.get(code)?.transactionCount ?? 0), 0)
    : scopeCounts[draftScope ?? 'WATCH']

  return (
    <div className={cx('flex flex-col', compact ? 'p-4' : 'gap-4')}>
      <div className="mb-3 flex items-center justify-between">
        <h2 className="text-[17px] font-extrabold">지역</h2>
        <Link to="/watch?mode=edit" className="text-xs font-bold text-lime">
          관심지역 편집 ›
        </Link>
      </div>

      <div className="flex flex-col gap-4">
        <section>
          <p className="mb-2 text-[11px] font-extrabold text-faint">내 관심지역</p>
          {watchOptions.length === 0 ? (
            <p className="rounded-inner border border-dashed border-line-input px-3 py-3 text-center text-xs text-faint">
              관심지역을 추가하면 여러 지역을 한 번에 볼 수 있어요.
            </p>
          ) : (
            <div className="flex flex-col gap-1.5">
              {watchOptions.map((r) => (
                <RegionChoiceRow
                  key={r.bjdCode}
                  selected={draftScope == null && draftCodes.includes(r.bjdCode)}
                  sidoName={r.sidoName}
                  label={r.guName}
                  count={r.transactionCount}
                  onClick={() => onToggleCode(r.bjdCode)}
                />
              ))}
            </div>
          )}
        </section>

        <section>
          <p className="mb-2 text-[11px] font-extrabold text-faint">더 넓게 보기</p>
          <div className="flex flex-col gap-1.5">
            {SCOPES.filter((s) => s.value !== 'WATCH').map((s) => (
              <RegionChoiceRow
                key={s.value}
                radio
                selected={draftCodes.length === 0 && draftScope === s.value}
                label={s.value === 'ALL' ? '전체' : `${s.label} 전체`}
                count={scopeCounts[s.value]}
                onClick={() => onChooseScope(s.value)}
              />
            ))}
          </div>
        </section>

        <p className="rounded-inner bg-white/[0.03] px-3 py-2.5 text-[11px] leading-[1.55] text-faint">
          관심지역 체크는 다중 선택 · 「더 넓게 보기」 선택 시 관심지역 체크는 해제됩니다.
        </p>
      </div>

      <div className={cx('mt-4 flex items-center justify-between border-t border-line pt-3', compact && '-mx-4 px-4')}>
        <span className="text-xs text-muted">
          거래 <b className="font-mono text-[13px] text-lime">{draftCount.toLocaleString()}</b>건
        </span>
        <Button className="h-10 px-5 text-xs" onClick={onApply}>
          적용
        </Button>
      </div>
    </div>
  )
}

function RegionChoiceRow({
  selected,
  sidoName,
  label,
  count,
  radio = false,
  onClick,
}: {
  selected: boolean
  sidoName?: string | null
  label: string
  count: number
  radio?: boolean
  onClick: () => void
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={cx(
        'flex items-center gap-3 rounded-inner border px-3.5 py-3 text-left transition',
        selected ? 'border-lime/40 bg-surface-2' : 'border-line-card bg-bg/55 hover:bg-surface-2',
      )}
    >
      <span
        className={cx(
          'flex h-[18px] w-[18px] shrink-0 items-center justify-center text-[11px] font-black',
          radio ? 'rounded-full' : 'rounded-md',
          selected ? 'bg-lime text-on-lime' : 'border-2 border-line-input text-transparent',
        )}
      >
        ✓
      </span>
      {sidoName && (
        <span
          className={cx(
            'shrink-0 rounded-tag px-1.5 py-0.5 text-[10px] font-extrabold',
            sidoName === '경기' ? 'bg-[rgba(125,169,255,0.13)] text-chart-2' : 'bg-lime-tint text-lime',
          )}
        >
          {sidoName}
        </span>
      )}
      <span className={cx('min-w-0 flex-1 truncate text-sm font-bold', selected ? 'text-ink' : 'text-muted')}>
        {label}
      </span>
      <span className="font-mono text-[11px] text-faint">{count.toLocaleString()}건</span>
    </button>
  )
}

function shortRegionName(name: string): string {
  const parts = name.split(' ')
  return parts.length > 1 && parts[parts.length - 1].endsWith('구') ? parts[parts.length - 1] : name
}

function namesLabel(names: string[]): string {
  if (names.length === 0) return '관심지역'
  if (names.length <= 2) return names.map(shortRegionName).join(' · ')
  return `${shortRegionName(names[0])} 외 ${names.length - 1}`
}

function regionFilterLabel(
  filters: TxFilters,
  watchOptions: WatchRegionOption[],
  regionMetaByCode: Map<string, RegionMeta>,
): string {
  if (filters.bjdCodes.length > 0) {
    return namesLabel(filters.bjdCodes.map((code) => regionMetaByCode.get(code)?.guName ?? code))
  }
  if (filters.gu) return namesLabel([filters.dong ? `${filters.gu} ${filters.dong}` : filters.gu])
  if (filters.scope === 'WATCH') return namesLabel(watchOptions.map((r) => r.guName))
  if (filters.scope === 'ALL') return '전체'
  return `${SCOPES.find((s) => s.value === filters.scope)?.label ?? filters.scope} 전체`
}

function TxSidebar({
  watched,
  loading,
  onSearch,
}: {
  watched: { displayName: string; guName: string; recentTransactionCount: number; latestSalePriceManwon: number | null; openAnnouncementCount: number }[]
  loading: boolean
  onSearch: () => void
}) {
  return (
    <aside className="hidden flex-col gap-4 lg:flex">
      <section className="rounded-card border border-line-card bg-surface p-4">
        <div className="mb-3 flex items-center justify-between">
          <h2 className="text-sm font-extrabold">단지 검색</h2>
          <button type="button" onClick={onSearch} className="text-xs font-bold text-lime">
            검색 ›
          </button>
        </div>
        <button
          type="button"
          onClick={onSearch}
          className="flex h-11 w-full items-center justify-between rounded-inner border border-line-input bg-bg px-3.5 text-left text-sm font-bold text-muted transition hover:border-lime/45"
        >
          단지명 검색
          <span className="text-lime">⌕</span>
        </button>
      </section>

      <section className="rounded-card border border-line-card bg-surface p-4">
        <div className="mb-3 flex items-center justify-between">
          <h2 className="text-sm font-extrabold">관심단지</h2>
          <span className="font-mono text-[11px] text-faint">{watched.length}개</span>
        </div>
        {loading ? (
          <div className="flex flex-col gap-2">
            <Skeleton className="h-14 rounded-inner" />
            <Skeleton className="h-14 rounded-inner" />
          </div>
        ) : watched.length === 0 ? (
          <p className="text-xs leading-relaxed text-faint">관심단지를 추가하면 새 실거래를 더 빠르게 볼 수 있어요.</p>
        ) : (
          <ul className="flex flex-col gap-2">
            {watched.slice(0, 4).map((c) => (
              <li key={`${c.guName}|${c.displayName}`} className="rounded-inner bg-bg/55 px-3 py-2.5">
                <p className="truncate text-sm font-extrabold text-ink">{c.displayName}</p>
                <p className="mt-1 text-[11px] text-faint">
                  {c.guName} · 30일 {c.recentTransactionCount}건
                  {c.openAnnouncementCount > 0 && ` · 공고 ${c.openAnnouncementCount}`}
                </p>
                {c.latestSalePriceManwon != null && (
                  <p className="mt-1 font-mono text-xs font-bold text-lime">{formatManwon(c.latestSalePriceManwon)}</p>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>
    </aside>
  )
}

function fmtContract(d: string | null): string | null {
  if (!d) return null
  const [, m, day] = d.split('-')
  return m && day ? `${m}.${day}` : d
}

function relativeSeen(iso: string): string {
  const diffMin = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 60000))
  if (diffMin < 1) return '방금 감지'
  if (diffMin < 60) return `${diffMin}분 전 감지`
  const h = Math.floor(diffMin / 60)
  if (h < 24) return `${h}시간 전 감지`
  return `${Math.floor(h / 24)}일 전 감지`
}

function isNewSeen(iso: string): boolean {
  return Date.now() - new Date(iso).getTime() < 24 * 60 * 60 * 1000
}

function fmtDateTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function priceLabel(t: RecentTransaction): string | null {
  if (!t.priceText) return null
  if (t.tradeType === 'MONTHLY' && t.monthlyRentManwon != null) {
    return `${t.priceText} / ${t.monthlyRentManwon.toLocaleString()}만`
  }
  return t.priceText
}

function addressLabel(sidoName: string | null | undefined, regionName: string, dong?: string | null): string {
  return [sidoName, regionName, dong].filter(Boolean).join(' ')
}

function TxRow({
  t,
  sidoName,
  onClick,
}: {
  t: RecentTransaction
  sidoName: string | null
  onClick: () => void
}) {
  const price = priceLabel(t)
  const contract = fmtContract(t.contractDate)
  const isFresh = isNewSeen(t.firstSeenAt)
  const delta = deltaLabel(t)
  return (
    <li>
      <button
        type="button"
        onClick={onClick}
        className="flex w-full items-center gap-3 rounded-card border border-line-card bg-surface px-4 py-3 text-left transition active:bg-surface-2 lg:hover:bg-surface-2"
      >
        <div className="flex shrink-0 flex-col items-start gap-1">
          {isFresh && <TagBadge color="var(--color-lime)">NEW</TagBadge>}
          <TagBadge color={TRADE_COLOR[t.tradeType] ?? 'var(--color-muted)'}>
            {TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType}
          </TagBadge>
        </div>
        <div className="min-w-0 flex-1">
          <p className="truncate text-sm font-bold text-ink">
            {t.complexName ?? '(단지 미상)'}
            {t.areaM2 != null && ` ${Math.round(t.areaM2)}㎡`}
            {t.floor != null && ` ${t.floor}층`}
          </p>
          <p className="mt-0.5 truncate text-xs text-faint">
            {addressLabel(sidoName, t.regionName, t.dong)}
            {contract && ` · 계약 ${contract}`}
          </p>
          <p className="mt-1 font-mono text-[11px] font-semibold text-lime">{relativeSeen(t.firstSeenAt)}</p>
        </div>
        <span className="flex shrink-0 flex-col items-end">
          {price && <span className="font-mono text-sm font-extrabold text-ink">{price}</span>}
          {delta && <span className={`font-mono text-[11px] font-semibold ${delta.cls}`}>{delta.text}</span>}
        </span>
        <span className="shrink-0 text-faint">›</span>
      </button>
    </li>
  )
}

function complexNormOf(name: string): string {
  return name.replace(/[\s()0-9차]/g, '')
}

/** 시트/모달 공용 셸 — 앱은 바텀시트, 웹(lg)은 중앙 모달 (§3.5 짝 규칙). */
/** T1 실거래 상세 — 바텀시트(앱)/중앙 모달(웹). 월세는 보증금/월세 2행, 단지 미상은 CTA 숨김. */
function TxDetailSheet({
  t,
  sidoName,
  onClose,
}: {
  t: RecentTransaction
  sidoName: string | null
  onClose: () => void
}) {
  const navigate = useNavigate()
  const norm = t.complexName ? complexNormOf(t.complexName) : ''
  const price = priceLabel(t)
  const area = t.areaM2 != null ? `${t.areaM2}㎡ (약 ${(t.areaM2 / PYEONG_TO_M2).toFixed(1)}평)` : null
  const floor = t.floor != null ? `${t.floor}층${t.buildingDong ? ` · ${t.buildingDong}` : ''}` : null
  const rows: { k: string; v: string }[] = []
  if (t.tradeType === 'MONTHLY') {
    if (t.priceText) rows.push({ k: '보증금', v: t.priceText })
    if (t.monthlyRentManwon != null) rows.push({ k: '월세', v: `${t.monthlyRentManwon.toLocaleString()}만` })
  } else if (price) {
    rows.push({ k: '거래금액', v: price })
  }
  if (t.contractDate) rows.push({ k: '계약일', v: t.contractDate })
  rows.push({ k: '신고/등록일', v: t.registeredAt ?? `${fmtDateTime(t.firstSeenAt)} 감지` })
  rows.push({ k: '감지 시각', v: relativeSeen(t.firstSeenAt) })
  if (area) rows.push({ k: '전용면적', v: area })
  if (floor) rows.push({ k: t.buildingDong ? '층 · 동' : '층', v: floor })
  if (t.buildYear != null) rows.push({ k: '건축년도', v: `${t.buildYear}년` })
  if (t.dealingType) rows.push({ k: '거래유형', v: t.dealingType })
  if (t.jibun) rows.push({ k: '지번', v: `${t.dong ?? ''} ${t.jibun}`.trim() })
  rows.push({ k: '출처', v: t.sourceName })

  return (
    <SheetShell onClose={onClose}>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <div className="flex items-center gap-2">
            <TagBadge color={TRADE_COLOR[t.tradeType] ?? 'var(--color-muted)'} className="shrink-0">
              {TRADE_TYPE_LABELS[t.tradeType] ?? t.tradeType}
            </TagBadge>
            <h2 className="truncate text-[17px] font-extrabold">{t.complexName ?? '(단지 미상)'}</h2>
          </div>
          <p className="mt-1 text-xs text-faint">
            {addressLabel(sidoName, t.regionName, t.dong)}
          </p>
        </div>
        {price && (
          <span className="shrink-0 font-mono text-[17px] font-extrabold text-ink">{price}</span>
        )}
      </div>

      <div className="mt-4 grid grid-cols-3 gap-2">
        <DetailPill k="계약" v={t.contractDate ? fmtContract(t.contractDate) ?? t.contractDate : '—'} />
        <DetailPill k="면적" v={t.areaM2 != null ? `${t.areaM2}㎡` : '—'} />
        <DetailPill k="층" v={floor ?? '—'} />
      </div>

      <dl className="mt-4 divide-y divide-line">
        {rows.map((r) => (
          <div key={r.k} className="flex justify-between gap-4 py-2.5">
            <dt className="text-sm text-muted">{r.k}</dt>
            <dd className="text-right font-mono text-sm font-semibold text-ink">{r.v}</dd>
          </div>
        ))}
      </dl>
      {norm && (
        <Button
          className="mt-5 h-[52px] w-full text-[15px]"
          onClick={() =>
            navigate(
              `/complex?gu=${encodeURIComponent(t.regionName)}&norm=${encodeURIComponent(norm)}&name=${encodeURIComponent(t.complexName ?? '')}`,
            )
          }
        >
          이 단지 시세 추이 보기 →
        </Button>
      )}
      <Button variant="secondary" size="cta" className="mt-2.5 w-full" onClick={onClose}>
        닫기
      </Button>
    </SheetShell>
  )
}

function DetailPill({ k, v }: { k: string; v: string }) {
  return (
    <div className="min-w-0 rounded-inner bg-bg/55 px-3 py-2.5">
      <p className="text-[10px] font-bold text-faint">{k}</p>
      <p className="mt-1 truncate font-mono text-xs font-extrabold text-ink">{v}</p>
    </div>
  )
}

function FilterSheet({ initial, guOptions, onApply, onClose }: {
  initial: TxFilters
  guOptions: string[]
  onApply: (f: TxFilters) => void
  onClose: () => void
}) {
  const [d, setD] = useState<TxFilters>(initial)
  const set = (patch: Partial<TxFilters>) => setD((prev) => ({ ...prev, ...patch }))
  const regions = useRegions(d.gu || null)
  // 결과 미리보기 (F2/F5 푸터 「거래 N건 보기」)
  const preview = useRecentTransactions(toParams(d))
  const monthly = d.tradeType === 'MONTHLY'
  const depositBased = monthly || d.tradeType === 'JEONSE'

  const priceFull = d.eokMin <= 0 && d.eokMax >= 50
  const priceReadout = priceFull ? '전체 금액' : `${d.eokMin > 0 ? fmtEok(d.eokMin) : ''}~${d.eokMax < 50 ? fmtEok(d.eokMax) : ''}억`

  const householdMin = d.householdCountMin ?? 0
  const householdMax = d.householdCountMax ?? HOUSEHOLD_COUNT_SLIDER_MAX
  const householdFull = d.householdCountMin == null && d.householdCountMax == null
  const householdReadout = householdFull
    ? '전체 세대수'
    : d.householdCountMin != null && d.householdCountMax != null
      ? `${d.householdCountMin.toLocaleString()}~${d.householdCountMax.toLocaleString()}세대`
      : d.householdCountMin != null
        ? `${d.householdCountMin.toLocaleString()}세대 이상`
        : `${d.householdCountMax!.toLocaleString()}세대 이하`

  const conv = (v: number) => (d.areaUnit === 'sqm' ? `${Math.round(v * PYEONG_TO_M2)}㎡` : `${v}평`)
  const areaFull = d.pyeongMin <= 0 && d.pyeongMax >= 60
  const areaReadout = areaFull ? '전체 면적' : `${d.pyeongMin > 0 ? conv(d.pyeongMin) : ''}~${d.pyeongMax < 60 ? conv(d.pyeongMax) : ''}`

  const builtDirect = !!(d.yearMin || d.yearMax)

  return (
    <SheetShell onClose={onClose}>
      <div className="flex items-center justify-between">
        <h2 className="text-[17px] font-extrabold">필터</h2>
        <button
          type="button"
          onClick={() => setD(EMPTY)}
          className="text-xs font-bold text-faint underline underline-offset-2"
        >
          전체 초기화
        </button>
      </div>

      <div className="mt-5 flex flex-col gap-6">
        {/* 거래유형 */}
        <FilterSection label="거래유형">
          <div className="flex flex-wrap gap-2">
            {FILTER_TYPES.map(({ label, value }) => (
              <FilterChip key={value} selected={d.tradeType === value} onClick={() => set({ tradeType: value })}>
                {label}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        <FilterSection label="매물유형">
          <div className="flex flex-wrap gap-2">
            {PROPERTY_TYPES.map(({ label, value }) => (
              <FilterChip
                key={value}
                selected={d.propertyTypes.includes(value)}
                onClick={() => {
                  const selected = d.propertyTypes.includes(value)
                  const propertyTypes = selected
                    ? d.propertyTypes.filter((type) => type !== value)
                    : [...d.propertyTypes, value]
                  set({
                    propertyTypes,
                    ...(!propertyTypes.includes('APARTMENT')
                      ? { householdCountMin: null, householdCountMax: null }
                      : {}),
                  })
                }}
              >
                {label}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        <FilterSection label="세대수" readout={householdReadout}>
          <RangeSlider
            min={0}
            max={HOUSEHOLD_COUNT_SLIDER_MAX}
            step={HOUSEHOLD_COUNT_SLIDER_STEP}
            value={[
              Math.min(householdMin, HOUSEHOLD_COUNT_SLIDER_MAX),
              Math.min(householdMax, HOUSEHOLD_COUNT_SLIDER_MAX),
            ]}
            onChange={([lo, hi]: [number, number]) => {
              const householdCountMin = lo <= 0 ? null : lo
              const householdCountMax = hi >= HOUSEHOLD_COUNT_SLIDER_MAX ? null : hi
              set({
                householdCountMin,
                householdCountMax,
                propertyTypes:
                  householdCountMin != null || householdCountMax != null
                    ? ['APARTMENT']
                    : d.propertyTypes,
              })
            }}
            aria-label="세대수"
          />
          <div className="mt-2 flex items-center gap-2">
            <PriceInput
              label="최소"
              ariaLabel="최소 세대수"
              value={d.householdCountMin?.toString() ?? ''}
              placeholder="0"
              onChange={(raw) => {
                const value = Number(raw)
                if (!raw || value <= 0) {
                  set({ householdCountMin: null })
                } else if (Number.isFinite(value)) {
                  set({
                    householdCountMin: d.householdCountMax != null
                      ? Math.min(Math.trunc(value), d.householdCountMax - 1)
                      : Math.trunc(value),
                    propertyTypes: ['APARTMENT'],
                  })
                }
              }}
              suffix="세대"
              step={1}
            />
            <span className="text-faint">~</span>
            <PriceInput
              label="최대"
              ariaLabel="최대 세대수"
              value={d.householdCountMax?.toString() ?? ''}
              placeholder="제한 없음"
              onChange={(raw) => {
                const value = Number(raw)
                if (!raw || value <= 0) {
                  set({ householdCountMax: null })
                } else if (Number.isFinite(value)) {
                  set({
                    householdCountMax: Math.max(
                      Math.trunc(value),
                      (d.householdCountMin ?? 0) + 1,
                    ),
                    propertyTypes: ['APARTMENT'],
                  })
                }
              }}
              suffix="세대"
              step={1}
            />
          </div>
          <p className="mt-2 text-[11px] text-faint">
            드래그는 5,000세대까지 50세대 단위이며, 오른쪽 끝은 상한 없음입니다. 직접 입력은 1세대 단위입니다.
            K-apt에서 총세대수가 확인된 아파트만 조회합니다.
          </p>
        </FilterSection>

        {/* 거래금액 (월세 선택 시 보증금) */}
        <FilterSection label={depositBased ? '보증금' : '거래금액'} readout={priceReadout}>
          <RangeSlider
            min={0}
            max={50}
            step={0.5}
            value={[d.eokMin, d.eokMax]}
            onChange={([lo, hi]: [number, number]) => set({ eokMin: lo, eokMax: hi })}
            aria-label="거래금액(억)"
          />
          <div className="mt-2 flex items-center gap-2">
            <PriceInput
              label="최소"
              value={d.eokMin === 0 ? '' : fmtEok(d.eokMin)}
              placeholder="0"
              onChange={(raw) => {
                const v = parseFloat(raw)
                if (!raw) set({ eokMin: 0 })
                else if (!Number.isNaN(v)) set({ eokMin: Math.max(0, Math.min(v, d.eokMax - 0.5)) })
              }}
              suffix="억"
            />
            <span className="text-faint">~</span>
            <PriceInput
              label="최대"
              value={d.eokMax >= 50 ? '' : fmtEok(d.eokMax)}
              placeholder="50"
              onChange={(raw) => {
                const v = parseFloat(raw)
                if (!raw) set({ eokMax: 50 })
                else if (!Number.isNaN(v)) set({ eokMax: Math.min(50, Math.max(v, d.eokMin + 0.5)) })
              }}
              suffix="억"
            />
          </div>
        </FilterSection>

        {/* 월세 (F8/F11 — 월세 선택 시에만) */}
        {monthly && (
          <FilterSection
            label="월세"
            readout={
              d.rentMin <= 0 && d.rentMax >= 300
                ? '전체'
                : `${d.rentMin > 0 ? d.rentMin : ''}~${d.rentMax < 300 ? `${d.rentMax}만` : ''}`
            }
          >
            <RangeSlider
              min={0}
              max={300}
              step={5}
              value={[d.rentMin, d.rentMax]}
              onChange={([lo, hi]: [number, number]) => set({ rentMin: lo, rentMax: hi })}
              aria-label="월세(만원)"
            />
            <label className="mt-3 flex items-center justify-between rounded-inner border border-line-card bg-surface-2 px-3.5 py-3">
              <span>
                <span className="block text-[13px] font-extrabold text-ink">환산 기준으로 정렬</span>
                <span className="mt-0.5 block text-[11px] text-faint">보증금 + 월세×100 환산가 높은 순</span>
              </span>
              <Toggle checked={d.sortConverted} onChange={(v) => set({ sortConverted: v })} aria-label="환산 기준으로 정렬" />
            </label>
          </FilterSection>
        )}

        {/* 면적 */}
        <FilterSection
          label="면적 (전용)"
          readout={areaReadout}
          right={
            <div className="flex rounded-btn bg-surface-2 p-0.5">
              {(['pyeong', 'sqm'] as const).map((u) => (
                <button
                  key={u}
                  type="button"
                  onClick={() => set({ areaUnit: u })}
                  className={cx(
                    'rounded-lg px-3 py-1 text-xs font-bold transition',
                    d.areaUnit === u ? 'bg-lime text-on-lime' : 'text-faint',
                  )}
                >
                  {u === 'pyeong' ? '평' : '㎡'}
                </button>
              ))}
            </div>
          }
        >
          <RangeSlider
            min={0}
            max={60}
            step={1}
            value={[d.pyeongMin, d.pyeongMax]}
            onChange={([lo, hi]: [number, number]) => set({ pyeongMin: lo, pyeongMax: hi })}
            aria-label="면적(평)"
          />
          <div className="mt-2 flex flex-wrap gap-1.5">
            {AREA_QUICK.map(({ label, lo, hi }) => (
              <FilterChip
                key={label}
                selected={d.pyeongMin === lo && d.pyeongMax === hi}
                onClick={() => set({ pyeongMin: lo, pyeongMax: hi })}
              >
                {label}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        {/* 층수 */}
        <FilterSection label="층수">
          <div className="flex gap-2">
            {(['저층', '중층', '고층'] as const).map((b) => (
              <FilterChip
                key={b}
                selected={d.floorBands.includes(b)}
                onClick={() =>
                  set({
                    floorBands: d.floorBands.includes(b)
                      ? d.floorBands.filter((x) => x !== b)
                      : [...d.floorBands, b],
                  })
                }
              >
                {b}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        {/* 연식 */}
        <FilterSection label="연식">
          <div className="flex flex-wrap gap-2">
            {BUILT_PRESETS.map(({ label, v }) => (
              <FilterChip
                key={label}
                selected={!builtDirect && d.builtPreset === v}
                onClick={() => set({ builtPreset: v, yearMin: '', yearMax: '' })}
              >
                {label}
              </FilterChip>
            ))}
          </div>
          <div className="mt-2 flex items-center gap-1.5">
            <YearInput value={d.yearMin} placeholder="시작년도" onChange={(v) => set({ yearMin: v, builtPreset: null })} />
            <span className="shrink-0 text-xs text-faint">~</span>
            <YearInput value={d.yearMax} placeholder="종료년도" onChange={(v) => set({ yearMax: v, builtPreset: null })} />
          </div>
          <p className="mt-1.5 text-[11px] text-faint">준공년도 직접 입력 (예: 2005 ~ 2020)</p>
        </FilterSection>

        {/* 지역 */}
        <FilterSection label="지역">
          <div className="flex gap-2">
            <GSelect value={d.gu} onChange={(v) => set({ gu: v, dong: '' })} placeholder="전체 자치구">
              {guOptions.map((g) => (
                <option key={g} value={g}>{g}</option>
              ))}
            </GSelect>
            <GSelect
              value={d.dong}
              onChange={(v) => set({ dong: v })}
              placeholder={d.gu ? '전체 동' : '구 먼저 선택'}
              disabled={!d.gu || regions.isLoading}
            >
              {regions.data?.map((r) => (
                <option key={r.bjdCode} value={r.dongName}>{r.dongName}</option>
              ))}
            </GSelect>
          </div>
        </FilterSection>

        {/* 계약 시점 (F2/F5 프리셋 + 직접 입력) */}
        <FilterSection label="계약 시점">
          <div className="mb-2 flex flex-wrap gap-1.5">
            {CONTRACT_PRESETS.map((p) => (
              <FilterChip
                key={p.label}
                selected={!d.dateFrom && !d.dateTo && d.contractPreset === p.v}
                onClick={() => set({ contractPreset: p.v, dateFrom: '', dateTo: '' })}
              >
                {p.label}
              </FilterChip>
            ))}
          </div>
          <div className="flex items-center gap-2">
            <Input
              type="date"
              value={d.dateFrom}
              onChange={(e) => set({ dateFrom: e.target.value, contractPreset: null })}
              className="flex-1 [color-scheme:dark]"
            />
            <span className="text-faint">~</span>
            <Input
              type="date"
              value={d.dateTo}
              onChange={(e) => set({ dateTo: e.target.value, contractPreset: null })}
              className="flex-1 [color-scheme:dark]"
            />
          </div>
        </FilterSection>
      </div>

      <Button size="cta" className="mt-6 w-full" onClick={() => onApply(d)}>
        거래 {preview.data ? preview.data.totalCount.toLocaleString() : '…'}건 보기
      </Button>
      <Button variant="secondary" size="cta" className="mt-2.5 w-full" onClick={onClose}>
        닫기
      </Button>
    </SheetShell>
  )
}

function PriceInput({ label, ariaLabel, value, placeholder, onChange, suffix, step = 0.5 }: {
  label: string
  ariaLabel?: string
  value: string
  placeholder: string
  onChange: (v: string) => void
  suffix: string
  step?: number
}) {
  return (
    <div className="flex min-w-0 flex-1 items-center gap-1.5 rounded-inner border border-line-input bg-bg px-3 py-2.5">
      <span className="shrink-0 text-xs text-faint">{label}</span>
      <input
        type="number"
        inputMode={step === 1 ? 'numeric' : 'decimal'}
        step={step}
        aria-label={ariaLabel}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder}
        className="min-w-0 flex-1 bg-transparent text-right font-mono text-sm font-bold text-ink caret-lime outline-none placeholder:font-normal placeholder:text-ghost"
      />
      <span className="shrink-0 text-xs text-faint">{suffix}</span>
    </div>
  )
}

function YearInput({ value, placeholder, onChange }: {
  value: string; placeholder: string; onChange: (v: string) => void
}) {
  return (
    <input
      type="text"
      inputMode="numeric"
      maxLength={4}
      value={value}
      onChange={(e) => onChange(e.target.value.replace(/[^0-9]/g, '').slice(0, 4))}
      placeholder={placeholder}
      className="min-w-0 flex-1 rounded-inner border border-line-input bg-bg px-2 py-2.5 text-center font-mono text-sm font-bold text-ink caret-lime outline-none placeholder:text-[11px] placeholder:font-normal placeholder:text-ghost"
    />
  )
}

function GSelect({ value, onChange, placeholder, disabled, children }: {
  value: string; onChange: (v: string) => void
  placeholder: string; disabled?: boolean; children: ReactNode
}) {
  return (
    <select
      value={value}
      onChange={(e) => onChange(e.target.value)}
      disabled={disabled}
      className="h-10 flex-1 rounded-inner border border-line-input bg-bg px-3 text-sm font-bold text-ink disabled:opacity-35"
    >
      <option value="">{placeholder}</option>
      {children}
    </select>
  )
}
