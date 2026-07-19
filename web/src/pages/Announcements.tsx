import { useState } from 'react'
import { SearchX, SlidersHorizontal } from 'lucide-react'
import { Link, useNavigate, useSearchParams } from 'react-router-dom'
import { MarginBadge } from '../components/MarginBadge'
import {
  Button,
  cx,
  DdayBadge,
  EmptyState,
  ErrorState,
  FilterChip,
  FilterSection,
  LoadingSwitch,
  SheetShell,
  Skeleton,
  TagBadge,
  Toggle,
} from '../components/ui'
import { ANNOUNCEMENT_SUPPLY_FILTERS, SUPPLY_TYPE_LABELS } from '../lib/constants'
import { useAnnouncements, useRegionGroups, type AnnouncementParams, type RegionScope } from '../lib/hooks'

const SIZE = 20

const SCOPES: { value: RegionScope; label: string }[] = [
  { value: 'WATCH', label: '관심지역만' },
  { value: 'SEOUL', label: '서울' },
  { value: 'GYEONGGI', label: '경기' },
  { value: 'ALL', label: '전체' },
]

const QUICK_SUPPLY_TYPES = ['PRIVATE_SALE', 'UNRANKED', 'HAPPY_HOUSE', 'PURCHASE_RENTAL', 'OFFICETEL'] as const

const MARGIN_GRADES = [
  { value: 'HIGH', label: '높음', on: 'border-up/45 bg-up/10 text-up' },
  { value: 'MID', label: '보통', on: 'border-warn/40 bg-warn/8 text-warn' },
  { value: 'LOW', label: '낮음', on: 'border-down/40 bg-down/8 text-down' },
  { value: 'UNAVAILABLE', label: '표본 부족', on: 'border-line-input bg-surface-3 text-ink-2' },
] as const

const STATUS_LABELS: Record<string, string> = { OPEN: '접수중', UPCOMING: '접수 예정', CLOSED: '마감' }

const PRESENTATION_TYPES = [
  { value: 'SALE', label: '분양' },
  { value: 'COMPLEX_RENTAL', label: '단지형 임대' },
  { value: 'SCATTERED_RENTAL', label: '매입·전세임대' },
] as const

const SUPPLY_COUNT_RANGES = [
  { label: '50세대 미만', min: null, max: 49 },
  { label: '50–99세대', min: 50, max: 99 },
  { label: '100–299세대', min: 100, max: 299 },
  { label: '300세대 이상', min: 300, max: null },
] as const

const RENTAL_SUPPLY_TYPES = new Set([
  'HAPPY_HOUSE',
  'NATIONAL_RENTAL',
  'PURCHASE_RENTAL',
  'JEONSE_RENTAL',
  'YOUTH_SAFE_HOUSE',
  'LONG_TERM_JEONSE',
])

interface AnnFilters {
  regions: string[]
  supplyTypes: string[]
  presentationType: '' | 'SALE' | 'COMPLEX_RENTAL' | 'SCATTERED_RENTAL'
  supplyCountMin: number | null
  supplyCountMax: number | null
  marginGrades: string[]
  status: '' | 'OPEN' | 'UPCOMING' | 'CLOSED'
  deadlineWithin: number | null
}

const EMPTY_FILTERS: AnnFilters = {
  regions: [],
  supplyTypes: [],
  presentationType: '',
  supplyCountMin: null,
  supplyCountMax: null,
  marginGrades: [],
  status: '',
  deadlineWithin: null,
}

function ddayOf(iso: string | null): number | null {
  if (!iso) return null
  const [y, m, d] = iso.split('-').map(Number)
  const today = new Date()
  const t0 = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  return Math.round((new Date(y, m - 1, d).getTime() - t0.getTime()) / 86400000)
}

/** 접수 기간 M/D 포맷 (W2 「7/3 – 7/5」) */
const md = (iso: string | null): string => {
  if (!iso) return '?'
  const m = /^\d{4}-(\d{2})-(\d{2})/.exec(iso)
  return m ? `${Number(m[1])}/${Number(m[2])}` : iso
}

function DeadlineLabel({ d, className }: { d: number | null; className?: string }) {
  if (d == null) return <span className={className ?? 'text-xs text-faint'}>일정 미정</span>
  if (d < 0) return <span className={className ?? 'text-xs text-faint'}>마감</span>
  if (d > 365) return <TagBadge color="var(--color-live)">접수중</TagBadge>
  return <DdayBadge d={d} className={className} />
}

function marginFallback(supplyType: string | null): string | undefined {
  return supplyType && RENTAL_SUPPLY_TYPES.has(supplyType) ? '임대형' : undefined
}

/** 주택형 축약: 084.9842A → 84A (M3 「59A +1.7억」) */
function shortHouseType(t: string): string {
  const m = /^(\d+(?:\.\d+)?)(.*)$/.exec(t)
  return m ? `${Math.round(Number(m[1]))}${m[2]}` : t
}

function marginAmount(manwon: number): string {
  const abs = Math.abs(manwon)
  const amount = abs >= 10000
    ? `${Number.isInteger(abs / 10000) ? abs / 10000 : (abs / 10000).toFixed(1)}억`
    : `${abs.toLocaleString()}만`
  return `${manwon >= 0 ? '+' : '-'}${amount}`
}

function toParams(f: AnnFilters, scope: RegionScope | undefined): AnnouncementParams {
  return {
    regions: f.regions.length > 0 ? f.regions : undefined,
    scope: f.regions.length > 0 ? undefined : scope,
    supplyTypes: f.supplyTypes.length > 0 ? f.supplyTypes : undefined,
    presentationType: f.presentationType || undefined,
    supplyCountMin: f.supplyCountMin ?? undefined,
    supplyCountMax: f.supplyCountMax ?? undefined,
    marginGrades: f.marginGrades.length > 0 ? f.marginGrades : undefined,
    status: f.status || undefined,
    deadlineWithin: f.deadlineWithin ?? undefined,
  }
}

function toggle(list: string[], v: string): string[] {
  return list.includes(v) ? list.filter((x) => x !== v) : [...list, v]
}

/** F1(웹 모달)/F4(앱 바텀시트) 공고 필터 — 다중 선택 + 결과 미리보기. */
function AnnouncementFilterSheet({ initial, scope, onApply, onClose }: {
  initial: AnnFilters
  scope: RegionScope | undefined
  onApply: (f: AnnFilters) => void
  onClose: () => void
}) {
  const [d, setD] = useState<AnnFilters>(initial)
  const [regionsExpanded, setRegionsExpanded] = useState(false)
  const set = (patch: Partial<AnnFilters>) => setD((prev) => ({ ...prev, ...patch }))
  const groups = useRegionGroups()
  // 결과 미리보기 (F1 푸터 「조건에 맞는 공고 N건」)
  const preview = useAnnouncements({ ...toParams(d, scope), page: 0, size: 1 })

  return (
    <SheetShell onClose={onClose}>
      <div className="flex items-center justify-between">
        <h2 className="text-[17px] font-extrabold">공고 필터</h2>
        <button
          type="button"
          onClick={() => setD(EMPTY_FILTERS)}
          className="text-xs font-bold text-faint underline underline-offset-2"
        >
          초기화
        </button>
      </div>

      <div className="mt-5 flex flex-col gap-6">
        <FilterSection label="지역">
          <div className="flex flex-col gap-2.5">
            {groups.data?.sidos.map((sido) => {
              const regions = regionsExpanded
                ? sido.regions
                : sido.regions.filter((r, i) => i < 6 || d.regions.includes(r.guName))
              const hidden = sido.regions.length - regions.length
              return (
                <div key={sido.sidoCode}>
                  <p className="mb-1.5 text-[11px] font-bold text-faint">{sido.sidoName}</p>
                  <div className="flex flex-wrap gap-1.5">
                    {regions.map((r) => (
                      <FilterChip
                        key={r.guName}
                        selected={d.regions.includes(r.guName)}
                        onClick={() => set({ regions: toggle(d.regions, r.guName) })}
                      >
                        {r.guName}
                      </FilterChip>
                    ))}
                    {hidden > 0 && (
                      <button
                        type="button"
                        onClick={() => setRegionsExpanded(true)}
                        className="rounded-btn border border-dashed border-line-input px-3 py-1.5 text-xs text-faint"
                      >
                        전체 {sido.regions.length}개 구 +
                      </button>
                    )}
                  </div>
                </div>
              )
            })}
          </div>
        </FilterSection>

        <FilterSection label="공급유형">
          <div className="flex flex-wrap gap-1.5">
            {ANNOUNCEMENT_SUPPLY_FILTERS.map((s) => (
              <FilterChip
                key={s}
                selected={d.supplyTypes.includes(s)}
                onClick={() => set({ supplyTypes: toggle(d.supplyTypes, s) })}
              >
                {SUPPLY_TYPE_LABELS[s] ?? s}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        <FilterSection label="매물유형">
          <div className="flex flex-wrap gap-1.5">
            {PRESENTATION_TYPES.map((type) => (
              <FilterChip
                key={type.value}
                selected={d.presentationType === type.value}
                onClick={() => set({
                  presentationType: d.presentationType === type.value ? '' : type.value,
                })}
              >
                {type.label}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        <FilterSection label="세대수">
          <div className="flex flex-wrap gap-1.5">
            {SUPPLY_COUNT_RANGES.map((range) => (
              <FilterChip
                key={range.label}
                selected={d.supplyCountMin === range.min && d.supplyCountMax === range.max}
                onClick={() => {
                  const selected = d.supplyCountMin === range.min && d.supplyCountMax === range.max
                  set({
                    supplyCountMin: selected ? null : range.min,
                    supplyCountMax: selected ? null : range.max,
                  })
                }}
              >
                {range.label}
              </FilterChip>
            ))}
          </div>
        </FilterSection>

        <FilterSection label="안전마진 등급">
          <div className="flex gap-1.5">
            {MARGIN_GRADES.map((g) => (
              <button
                key={g.value}
                type="button"
                onClick={() => set({ marginGrades: toggle(d.marginGrades, g.value) })}
                className={cx(
                  'flex-1 rounded-inner border py-2.5 text-xs font-bold transition',
                  d.marginGrades.includes(g.value)
                    ? `border-[1.5px] font-extrabold ${g.on}`
                    : 'border-line-input bg-surface-2 text-muted',
                )}
              >
                {g.label}
              </button>
            ))}
          </div>
        </FilterSection>

        <div className="grid grid-cols-1 gap-5">
          <FilterSection label="접수 상태">
            <div className="flex gap-1.5">
              {(['OPEN', 'UPCOMING', 'CLOSED'] as const).map((s) => (
                <FilterChip
                  key={s}
                  selected={d.status === s}
                  onClick={() => set({ status: d.status === s ? '' : s })}
                  className="flex-1 justify-center"
                >
                  {STATUS_LABELS[s]}
                </FilterChip>
              ))}
            </div>
          </FilterSection>
          <FilterSection label="마감까지">
            <div className="flex gap-1.5">
              {[{ label: 'D-3 이내', v: 3 }, { label: 'D-7 이내', v: 7 }, { label: '전체', v: null }].map((o) => (
                <FilterChip
                  key={o.label}
                  selected={d.deadlineWithin === o.v}
                  onClick={() => set({ deadlineWithin: o.v })}
                  className="flex-1 justify-center"
                >
                  {o.label}
                </FilterChip>
              ))}
            </div>
          </FilterSection>
        </div>
      </div>

      <div className="mt-6 flex items-center gap-4 border-t border-line pt-4">
        <span className="shrink-0 text-xs text-ink-2">
          조건에 맞는 공고{' '}
          <b className="font-mono text-[13px] font-bold text-lime">
            {preview.data ? preview.data.totalCount : '…'}
          </b>
          건
        </span>
        <Button size="cta" className="flex-1" onClick={() => onApply(d)}>
          적용하기
        </Button>
      </div>
    </SheetShell>
  )
}

/** W2(웹 테이블)/M3(앱 카드) 공고 목록 + E1 빈 상태. 필터는 URL과 동기화(§4). */
export default function Announcements() {
  const [searchParams, setSearchParams] = useSearchParams()
  const navigate = useNavigate()
  const [sheetOpen, setSheetOpen] = useState(false)

  const csv = (key: string): string[] => searchParams.get(key)?.split(',').filter(Boolean) ?? []
  const statusParam = searchParams.get('status')
  const filters: AnnFilters = {
    regions: csv('regions'),
    supplyTypes: csv('supplyTypes'),
    presentationType: (searchParams.get('presentationType') ?? '') as AnnFilters['presentationType'],
    supplyCountMin: searchParams.get('supplyCountMin') ? Number(searchParams.get('supplyCountMin')) : null,
    supplyCountMax: searchParams.get('supplyCountMax') ? Number(searchParams.get('supplyCountMax')) : null,
    marginGrades: csv('marginGrades'),
    status: statusParam == null
      ? 'OPEN'
      : statusParam === 'ALL'
        ? ''
        : statusParam as AnnFilters['status'],
    deadlineWithin: searchParams.get('deadlineWithin') ? Number(searchParams.get('deadlineWithin')) : null,
  }
  const scope = (searchParams.get('scope') as RegionScope) || (filters.regions.length > 0 ? undefined : 'WATCH')
  const page = Number(searchParams.get('page') ?? 0)

  const { data, isLoading, isError, refetch } = useAnnouncements({
    ...toParams(filters, scope),
    page,
    size: SIZE,
  })

  const patchParams = (patch: Record<string, string | null>) => {
    const next = new URLSearchParams(searchParams)
    for (const [k, v] of Object.entries(patch)) {
      if (v == null || v === '') next.delete(k)
      else next.set(k, v)
    }
    if (!('page' in patch)) next.delete('page')
    setSearchParams(next, { replace: true })
  }

  const applyFilters = (f: AnnFilters) => {
    patchParams({
      regions: f.regions.join(',') || null,
      supplyTypes: f.supplyTypes.join(',') || null,
      presentationType: f.presentationType || null,
      supplyCountMin: f.supplyCountMin != null ? String(f.supplyCountMin) : null,
      supplyCountMax: f.supplyCountMax != null ? String(f.supplyCountMax) : null,
      marginGrades: f.marginGrades.join(',') || null,
      status: f.status || 'ALL',
      deadlineWithin: f.deadlineWithin != null ? String(f.deadlineWithin) : null,
    })
    setSheetOpen(false)
  }

  // E1/W2 활성 필터 칩 — 개별 제거
  const activeChips: { label: string; remove: () => void }[] = [
    ...filters.regions.map((r) => ({
      label: r,
      remove: () => patchParams({ regions: filters.regions.filter((x) => x !== r).join(',') || null }),
    })),
    ...filters.supplyTypes.map((s) => ({
      label: SUPPLY_TYPE_LABELS[s] ?? s,
      remove: () => patchParams({ supplyTypes: filters.supplyTypes.filter((x) => x !== s).join(',') || null }),
    })),
    ...(filters.presentationType
      ? [{
          label: PRESENTATION_TYPES.find((type) => type.value === filters.presentationType)?.label
            ?? filters.presentationType,
          remove: () => patchParams({ presentationType: null }),
        }]
      : []),
    ...(filters.supplyCountMin != null || filters.supplyCountMax != null
      ? [{
          label: SUPPLY_COUNT_RANGES.find(
            (range) => range.min === filters.supplyCountMin && range.max === filters.supplyCountMax,
          )?.label ?? '세대수',
          remove: () => patchParams({ supplyCountMin: null, supplyCountMax: null }),
        }]
      : []),
    ...filters.marginGrades.map((g) => ({
      label: `마진 ${MARGIN_GRADES.find((m) => m.value === g)?.label ?? g}`,
      remove: () => patchParams({ marginGrades: filters.marginGrades.filter((x) => x !== g).join(',') || null }),
    })),
    ...(filters.status && filters.status !== 'OPEN'
      ? [{ label: STATUS_LABELS[filters.status], remove: () => patchParams({ status: 'ALL' }) }]
      : []),
    ...(filters.deadlineWithin != null
      ? [{ label: `D-${filters.deadlineWithin} 이내`, remove: () => patchParams({ deadlineWithin: null }) }]
      : []),
  ]

  const totalPages = data ? Math.max(1, Math.ceil(data.totalCount / SIZE)) : 1
  const activeRegionLabel =
    filters.regions.length > 0 ? filters.regions.join(' · ') : SCOPES.find((s) => s.value === scope)?.label ?? '관심지역만'

  // E1 조건 요약 첫 줄 (「지금 서초구에 접수중인 행복주택 공고가 없습니다」)
  const emptyHeadline = [
    '지금',
    filters.regions.length > 0 ? `${filters.regions.join('·')}에` : null,
    filters.status === 'OPEN' ? '접수중인' : filters.status === 'UPCOMING' ? '접수 예정인' : null,
    filters.supplyTypes.length > 0 ? filters.supplyTypes.map((s) => SUPPLY_TYPE_LABELS[s] ?? s).join('·') : null,
    '공고가 없습니다',
  ]
    .filter(Boolean)
    .join(' ')

  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-baseline justify-between gap-3">
        <h1 className="text-[22px] font-extrabold tracking-tight">공고</h1>
        <div className="flex items-center gap-3">
          <span className="hidden rounded-btn bg-surface-2 px-2.5 py-1 font-mono text-[11px] font-semibold text-lime sm:inline-flex">
            {activeRegionLabel}
          </span>
          <label className="flex min-h-11 items-center gap-2 text-xs font-bold text-muted lg:min-h-0">
            접수중만
            <Toggle
              checked={filters.status === 'OPEN'}
              onChange={(checked) => patchParams({ status: checked ? 'OPEN' : 'ALL' })}
              aria-label="접수중인 공고만 보기"
            />
          </label>
        </div>
      </div>

      {/* 지역범위 + 공급유형 퀵필터 — 긴 목록에서도 모바일 상단에 유지 */}
      <div className="sticky top-0 z-20 -mx-[18px] flex flex-col gap-2 bg-bg/95 px-[18px] py-2 backdrop-blur-md lg:static lg:mx-0 lg:bg-transparent lg:px-0 lg:py-0 lg:backdrop-blur-none">
        <div className="flex items-center gap-2 overflow-x-auto">
          {SCOPES.map((s) => (
            <FilterChip
              key={s.value}
              selected={filters.regions.length === 0 && scope === s.value}
              onClick={() => patchParams({ scope: s.value, regions: null })}
              className="shrink-0"
            >
              {s.label}
            </FilterChip>
          ))}
          <button
            type="button"
            onClick={() => setSheetOpen(true)}
            className={cx(
              'ml-auto flex h-11 shrink-0 items-center gap-1.5 rounded-btn border px-3 text-xs font-bold transition lg:h-auto lg:py-1.5',
              activeChips.length > 0 ? 'border-lime/40 bg-lime-tint text-lime' : 'border-line-input bg-surface-2 text-muted',
            )}
          >
            <SlidersHorizontal size={13} strokeWidth={2} />
            필터{activeChips.length > 0 && <span className="font-mono">{activeChips.length}</span>}
          </button>
        </div>
        <div className="flex gap-2 overflow-x-auto">
          <FilterChip
            selected={filters.supplyTypes.length === 0}
            onClick={() => patchParams({ supplyTypes: null })}
            className="shrink-0"
          >
            전체
          </FilterChip>
          {QUICK_SUPPLY_TYPES.map((supplyType) => (
            <FilterChip
              key={supplyType}
              selected={filters.supplyTypes.length === 1 && filters.supplyTypes[0] === supplyType}
              onClick={() => patchParams({
                supplyTypes: filters.supplyTypes.length === 1 && filters.supplyTypes[0] === supplyType
                  ? null
                  : supplyType,
              })}
              className="shrink-0"
            >
              {SUPPLY_TYPE_LABELS[supplyType]}
            </FilterChip>
          ))}
        </div>
      </div>

      {/* 활성 필터 칩 (E1과 동일 패턴 — 개별 ✕ 제거) */}
      {activeChips.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5">
          {activeChips.map((c) => (
            <FilterChip key={c.label} selected onClick={c.remove}>
              {c.label} ✕
            </FilterChip>
          ))}
        </div>
      )}

      {isLoading && (
        <LoadingSwitch
          skeleton={
            <div className="flex flex-col gap-2">
              <Skeleton className="h-[92px] rounded-card" />
              <Skeleton className="h-[92px] rounded-card" />
              <Skeleton className="h-[92px] rounded-card" />
              <Skeleton className="h-[92px] rounded-card" />
            </div>
          }
        />
      )}

      {isError && (
        <ErrorState icon={<SearchX />} title="공고를 불러오지 못했어요" onRetry={() => refetch()} />
      )}

      {/* E1 빈 상태 — 막다른 화면 금지 */}
      {data && data.totalCount === 0 && (
        <EmptyState
          icon={<SearchX />}
          title={emptyHeadline}
          description="조건을 조금 넓히거나, 새 공고가 뜨면 알림으로 받아보세요."
          action={
            <div className="flex flex-wrap items-center justify-center gap-2">
              {filters.status === 'OPEN' && (
                <Button variant="secondary" onClick={() => patchParams({ status: 'ALL' })}>
                  접수 예정 포함
                </Button>
              )}
              <Button variant="secondary" onClick={() => patchParams({ scope: 'ALL', regions: null })}>
                서울·경기 전체로 넓히기
              </Button>
              <Button variant="secondary" onClick={() => setSearchParams({}, { replace: true })}>
                필터 초기화
              </Button>
              <Button onClick={() => navigate('/settings')}>이 조건으로 새 공고 알림 받기</Button>
            </div>
          }
        />
      )}

      {data && data.totalCount > 0 && (
        <>
          <p className="font-mono text-xs font-medium text-faint">총 {data.totalCount}건</p>

          {/* 웹 테이블 (lg 이상) — 공고 | 공급유형 | 접수 기간 | 안전마진 | 마감 */}
          <div className="hidden lg:block">
            <div className="grid grid-cols-[1fr_110px_150px_110px_96px] gap-3 border-b border-line px-4 pb-2 text-[11px] font-bold text-muted">
              <span>공고</span>
              <span>공급유형</span>
              <span>접수 기간</span>
              <span>안전마진</span>
              <span>마감</span>
            </div>
            <ul>
              {data.items.map((a) => {
                const d = ddayOf(a.applyEnd)
                const closing = d != null && d >= 0 && d <= 1
                return (
                  <li key={a.id}>
                    <Link
                      to={`/announcements/${a.id}`}
                      className={cx(
                        'grid grid-cols-[1fr_110px_150px_110px_96px] items-center gap-3 border-b px-4 py-3 transition hover:bg-surface',
                        closing ? 'border-warn/25 bg-warn/4' : 'border-line',
                      )}
                    >
                      <span className="min-w-0">
                        <span className="block truncate text-sm font-bold text-ink">
                          {a.title ?? '(제목 없음)'}
                        </span>
                        <span className="mt-0.5 block text-[11px] text-faint">
                          {[a.regionName, a.priceCap ? '분양가상한' : null, a.sourceName]
                            .filter(Boolean)
                            .join(' · ')}
                        </span>
                      </span>
                      <span>
                        <TagBadge color="var(--color-muted)">
                          {SUPPLY_TYPE_LABELS[a.supplyType ?? ''] ?? a.supplyType ?? '기타'}
                        </TagBadge>
                      </span>
                      <span className="font-mono text-xs font-medium text-muted">
                        {md(a.applyStart)} – {md(a.applyEnd)}
                      </span>
                      <span className="flex flex-col items-start gap-0.5">
                        <MarginBadge grade={a.marginGrade} fallbackLabel={marginFallback(a.supplyType)} />
                        {a.marginHouseType && a.marginManwon != null && (
                          <span className="font-mono text-[11px] font-bold text-up">
                            {shortHouseType(a.marginHouseType)} {marginAmount(a.marginManwon)}
                          </span>
                        )}
                      </span>
                      <span><DeadlineLabel d={d} /></span>
                    </Link>
                  </li>
                )
              })}
            </ul>
          </div>

          {/* 앱 카드 (lg 미만) */}
          <ul className="flex flex-col gap-2.5 lg:hidden">
            {data.items.map((a) => {
              const d = ddayOf(a.applyEnd)
              const closing = d != null && d >= 0 && d <= 1
              return (
                <li key={a.id}>
                  <Link
                    to={`/announcements/${a.id}`}
                    className={cx(
                      'flex min-h-[84px] items-center gap-3 rounded-card border bg-surface px-4 py-3 transition active:bg-surface-2',
                      closing ? 'border-warn/30' : 'border-line-card',
                    )}
                  >
                    <div className="flex w-[62px] shrink-0 flex-col items-start gap-1">
                      <TagBadge color="var(--color-muted)">
                        {SUPPLY_TYPE_LABELS[a.supplyType ?? ''] ?? a.supplyType ?? '기타'}
                      </TagBadge>
                      <MarginBadge grade={a.marginGrade} fallbackLabel={marginFallback(a.supplyType)} />
                    </div>
                    <div className="min-w-0 flex-1">
                      <p className="truncate text-sm font-extrabold text-ink">{a.title ?? '(제목 없음)'}</p>
                      <p className="mt-1 truncate text-[11px] text-faint">
                        {[a.regionName, `접수 ${md(a.applyStart)}–${md(a.applyEnd)}`, a.sourceName]
                          .filter(Boolean)
                          .join(' · ')}
                      </p>
                      {a.marginHouseType && a.marginManwon != null && (
                        <p
                          className={`mt-1 font-mono text-[11px] font-bold ${a.marginManwon >= 0 ? 'text-up' : 'text-down'}`}
                        >
                          {shortHouseType(a.marginHouseType)} {marginAmount(a.marginManwon)}
                        </p>
                      )}
                    </div>
                    <span className="shrink-0"><DeadlineLabel d={d} /></span>
                    <span className="shrink-0 text-faint">›</span>
                  </Link>
                </li>
              )
            })}
          </ul>

          {/* W2 숫자 페이지네이션 (「1 2 3 · 총 N건」) */}
          {data.totalCount > SIZE && (
            <nav className="flex items-center justify-center gap-1.5 pt-2" aria-label="페이지">
              <Button variant="secondary" disabled={page === 0} onClick={() => patchParams({ page: String(page - 1) })} className="h-8 px-3 text-xs">
                이전
              </Button>
              {Array.from({ length: totalPages }, (_, i) => i)
                .filter((i) => Math.abs(i - page) <= 2 || i === 0 || i === totalPages - 1)
                .map((i, idx, arr) => (
                  <span key={i} className="flex items-center gap-1.5">
                    {idx > 0 && arr[idx - 1] !== i - 1 && <span className="text-xs text-faint">…</span>}
                    <button
                      type="button"
                      onClick={() => patchParams({ page: String(i) })}
                      className={cx(
                        'h-8 min-w-8 rounded-btn px-2 font-mono text-xs font-bold transition',
                        i === page ? 'bg-lime text-on-lime' : 'text-muted hover:bg-surface-2',
                      )}
                    >
                      {i + 1}
                    </button>
                  </span>
                ))}
              <Button
                variant="secondary"
                disabled={page >= totalPages - 1}
                onClick={() => patchParams({ page: String(page + 1) })}
                className="h-8 px-3 text-xs"
              >
                다음
              </Button>
            </nav>
          )}
        </>
      )}

      {sheetOpen && (
        <AnnouncementFilterSheet
          initial={filters}
          scope={scope}
          onApply={applyFilters}
          onClose={() => setSheetOpen(false)}
        />
      )}
    </div>
  )
}
