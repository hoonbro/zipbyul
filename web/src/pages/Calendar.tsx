import { useState } from 'react'
import { CalendarX2, ChevronLeft, ChevronRight, SlidersHorizontal } from 'lucide-react'
import { Link, useSearchParams } from 'react-router-dom'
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
} from '../components/ui'
import { EVENT_TYPE_LABELS } from '../lib/constants'
import { useCalendar, type RegionScope } from '../lib/hooks'
import type { CalendarItem } from '../lib/types'

const WEEK = ['일', '월', '화', '수', '목', '금', '토']

const SCOPES: { value: RegionScope; label: string }[] = [
  { value: 'WATCH', label: '관심지역만' },
  { value: 'SEOUL', label: '서울' },
  { value: 'GYEONGGI', label: '경기' },
  { value: 'ALL', label: '전체' },
]

/** 일정 유형 그룹 (F3/F6 체크박스) — API types 파라미터로 확장 */
const TYPE_GROUPS = [
  {
    key: 'START',
    label: '접수 시작 · 당첨자 발표',
    color: 'var(--color-lime)',
    types: ['APPLICATION_START', 'WINNER_ANNOUNCEMENT', 'ANNOUNCEMENT_NEW'],
  },
  {
    key: 'DEADLINE',
    label: '접수 마감',
    color: 'var(--color-warn)',
    types: ['APPLICATION_DEADLINE', 'DOCUMENT_SUBMIT'],
  },
  { key: 'CONTRACT', label: '계약 기간', color: 'var(--color-ghost)', types: ['CONTRACT'] },
  {
    key: 'POLICY',
    label: '기준금리 · 정책 일정',
    color: 'var(--color-chart-2)',
    types: ['RATE_DECISION', 'POLICY_ANNOUNCEMENT', 'MARKET_INDEX_UPDATED'],
  },
] as const

type TypeGroupKey = (typeof TYPE_GROUPS)[number]['key']

/** W4 헤더 퀵 칩 — 전체/접수 마감/당첨 발표/금리 (단일 그룹 바로가기) */
const QUICK_TYPE_CHIPS: { keys: TypeGroupKey[]; label: string }[] = [
  { keys: [], label: '전체' },
  { keys: ['DEADLINE'], label: '접수 마감' },
  { keys: ['START'], label: '당첨 발표' },
  { keys: ['POLICY'], label: '금리' },
]

function groupsToTypes(keys: TypeGroupKey[]): string[] {
  return TYPE_GROUPS.filter((g) => keys.includes(g.key)).flatMap((g) => [...g.types])
}

/** 이벤트 유형 색 (F3 범례): 시작·발표 lime / 마감 warn / 계약 ghost / 금리·정책 chart-2 */
const EVENT_COLOR: Record<string, string> = {
  APPLICATION_START: 'var(--color-lime)',
  ANNOUNCEMENT_NEW: 'var(--color-lime)',
  WINNER_ANNOUNCEMENT: 'var(--color-lime)',
  APPLICATION_DEADLINE: 'var(--color-warn)',
  DOCUMENT_SUBMIT: 'var(--color-warn)',
  CONTRACT: 'var(--color-ghost)',
  RATE_DECISION: 'var(--color-chart-2)',
  POLICY_ANNOUNCEMENT: 'var(--color-chart-2)',
  MARKET_INDEX_UPDATED: 'var(--color-chart-2)',
  TRANSACTION_NEW: 'var(--color-live)',
}

const LEGEND = [
  { label: '접수 시작 · 당첨자 발표', color: 'var(--color-lime)' },
  { label: '접수 마감', color: 'var(--color-warn)' },
  { label: '계약 기간', color: 'var(--color-ghost)' },
  { label: '기준금리 · 정책', color: 'var(--color-chart-2)' },
] as const

const pad = (n: number) => String(n).padStart(2, '0')
const toISO = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
const addDays = (d: Date, n: number) => new Date(d.getFullYear(), d.getMonth(), d.getDate() + n)

const now = new Date()
const TODAY = new Date(now.getFullYear(), now.getMonth(), now.getDate())
const TODAY_ISO = toISO(TODAY)

type DisplayEvent = CalendarItem & {
  /** 같은 공고의 접수시작이 마감 카드에 흡수됐을 때의 접수 정보 */
  apply?: { startDday: number; startDate: string; sameDay: boolean; ongoing: boolean }
}

/** 같은 공고의 접수시작+접수마감을 한 '접수' 카드(마감일 기준)로 병합. */
function buildDisplay(items: CalendarItem[]): DisplayEvent[] {
  const startByRef = new Map<string, CalendarItem>()
  const deadlineRefs = new Set<string>()
  for (const it of items) {
    const key = `${it.refType}:${it.refId}`
    if (it.eventType === 'APPLICATION_START') startByRef.set(key, it)
    else if (it.eventType === 'APPLICATION_DEADLINE') deadlineRefs.add(key)
  }
  const out: DisplayEvent[] = []
  for (const it of items) {
    const key = `${it.refType}:${it.refId}`
    if (it.eventType === 'APPLICATION_START' && deadlineRefs.has(key)) continue // 마감 카드에 흡수
    if (it.eventType === 'APPLICATION_DEADLINE') {
      const start = startByRef.get(key)
      if (start) {
        out.push({
          ...it,
          apply: {
            startDday: start.dDay,
            startDate: start.eventDate,
            sameDay: start.eventDate === it.eventDate,
            ongoing: start.dDay <= 0 && it.dDay >= 0,
          },
        })
        continue
      }
    }
    out.push(it)
  }
  return out
}

function eventLabel(c: DisplayEvent): string {
  if (c.apply != null || c.eventType === 'APPLICATION_DEADLINE') {
    return c.dDay < 0 ? '접수 마감' : '접수'
  }
  return EVENT_TYPE_LABELS[c.eventType] ?? c.eventType
}

function dateDividerColor(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number)
  const dow = new Date(y, m - 1, d).getDay()
  return dow === 0 ? 'text-down' : dow === 6 ? 'text-chart-2' : 'text-ink-2'
}

function dateDividerText(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number)
  const dow = new Date(y, m - 1, d).getDay()
  return `${m}월 ${d}일 (${WEEK[dow]})${iso === TODAY_ISO ? ' · 오늘' : ''}`
}

function EventCard({ c }: { c: DisplayEvent }) {
  const isAnn = c.refType === 'ANNOUNCEMENT' && c.refId != null
  const color = EVENT_COLOR[c.eventType] ?? 'var(--color-muted)'
  const dateText =
    c.apply && !c.apply.sameDay ? `${c.apply.startDate.slice(5)} ~ ${c.eventDate.slice(5)}` : c.eventDate.slice(5)
  const inner = (
    <>
      <span className="w-[3px] shrink-0 rounded-full" style={{ background: color }} />
      <div className="min-w-0 flex-1">
        <div className="mb-1 flex flex-wrap items-center gap-1.5">
          <TagBadge color={color}>{eventLabel(c)}</TagBadge>
          {c.apply?.sameDay && <TagBadge color="var(--color-live)">당일접수</TagBadge>}
          {c.apply?.ongoing && <TagBadge color="var(--color-live)">접수중</TagBadge>}
          {c.regionName && <span className="text-xs text-faint">{c.regionName}</span>}
          {c.marginGrade && <MarginBadge grade={c.marginGrade} className="px-1.5 py-0.5 text-[10px]" />}
          {c.priceCap && <TagBadge color="var(--color-muted)">분상제</TagBadge>}
          {c.unranked && <TagBadge color="var(--color-muted)">무순위</TagBadge>}
        </div>
        <p className="mb-1.5 truncate text-[15px] font-bold text-ink">{c.title ?? '(제목 없음)'}</p>
        <p className="flex items-center gap-2 text-[11px] text-muted">
          <span className="font-mono">{dateText}</span>
          {c.currentRate != null && (
            <span className="font-mono font-bold text-ink-2">현재 {c.currentRate}%</span>
          )}
          {c.sourceName && <span className="text-faint">· {c.sourceName}</span>}
        </p>
      </div>
      <div className="flex flex-col items-end justify-center">
        {c.dDay < 0 ? (
          <span className="text-xs font-bold text-faint">지남</span>
        ) : c.dDay > 365 ? (
          <TagBadge color="var(--color-live)">접수중</TagBadge>
        ) : (
          <DdayBadge d={c.dDay} />
        )}
      </div>
    </>
  )
  const cls = cx(
    'flex items-stretch gap-3 rounded-card border border-line-card bg-surface p-3.5',
    c.dDay < 0 && 'opacity-60',
  )
  return isAnn ? (
    <Link to={`/announcements/${c.refId}`} className={cx(cls, 'transition active:bg-surface-2')}>
      {inner}
    </Link>
  ) : (
    <div className={cls}>{inner}</div>
  )
}

/** F3(웹 모달)/F6(앱 바텀시트) 캘린더 필터 — 유형 다중 체크 + 지역범위 + 미리보기. */
function CalendarFilterSheet({ initial, month, region, onApply, onClose }: {
  initial: { groups: TypeGroupKey[]; scope: RegionScope }
  month: { from: string; to: string; label: string }
  region: string | undefined
  onApply: (v: { groups: TypeGroupKey[]; scope: RegionScope }) => void
  onClose: () => void
}) {
  const [groups, setGroups] = useState<TypeGroupKey[]>(initial.groups)
  const [scope, setScope] = useState<RegionScope>(initial.scope)
  // 결과 미리보기 (F3 푸터 「이번 달 일정 N건」)
  const preview = useCalendar({
    from: month.from,
    to: month.to,
    types: groups.length > 0 ? groupsToTypes(groups) : undefined,
    region,
    scope: region ? undefined : scope,
  })

  return (
    <SheetShell onClose={onClose}>
      <div className="flex items-center justify-between">
        <h2 className="text-[17px] font-extrabold">캘린더 필터</h2>
        <button
          type="button"
          onClick={() => {
            setGroups([])
            setScope('WATCH')
          }}
          className="text-xs font-bold text-faint underline underline-offset-2"
        >
          초기화
        </button>
      </div>

      <div className="mt-5 flex flex-col gap-6">
        <FilterSection label="일정 유형">
          <div className="flex flex-col gap-1.5">
            {TYPE_GROUPS.map((g) => {
              const checked = groups.includes(g.key)
              return (
                <button
                  key={g.key}
                  type="button"
                  onClick={() =>
                    setGroups(checked ? groups.filter((k) => k !== g.key) : [...groups, g.key])
                  }
                  className={cx(
                    'flex items-center gap-2.5 rounded-inner border px-3.5 py-3 text-left transition',
                    checked ? 'border-[1.5px] bg-surface-2' : 'border-line-card bg-surface',
                  )}
                  style={checked ? { borderColor: `color-mix(in srgb, ${g.color} 40%, transparent)` } : undefined}
                >
                  <span
                    className={cx(
                      'flex h-[17px] w-[17px] shrink-0 items-center justify-center rounded-[5px] text-[11px] font-black',
                      !checked && 'border-2 border-line-input',
                    )}
                    style={checked ? { background: g.color, color: 'var(--color-on-lime)' } : undefined}
                  >
                    {checked && '✓'}
                  </span>
                  <span aria-hidden className="h-2 w-2 shrink-0 rounded-[2px]" style={{ background: g.color }} />
                  <span className={cx('flex-1 text-[13px]', checked ? 'font-bold text-ink' : 'font-semibold text-muted')}>
                    {g.label}
                  </span>
                </button>
              )
            })}
          </div>
        </FilterSection>

        <FilterSection label="지역 범위">
          <div className="flex gap-1.5">
            {SCOPES.map((s) => (
              <FilterChip
                key={s.value}
                selected={!region && scope === s.value}
                onClick={() => setScope(s.value)}
                className="flex-1 justify-center"
              >
                {s.label}
              </FilterChip>
            ))}
          </div>
        </FilterSection>
      </div>

      <div className="mt-6 flex items-center gap-4 border-t border-line pt-4">
        <span className="shrink-0 text-xs text-ink-2">
          {month.label} 일정{' '}
          <b className="font-mono text-[13px] font-bold text-lime">{preview.data ? preview.data.length : '…'}</b>건
        </span>
        <Button size="cta" className="flex-1" onClick={() => onApply({ groups, scope })}>
          적용하기
        </Button>
      </div>
    </SheetShell>
  )
}

/** W4/M5 통합 캘린더 — 월 그리드(웹)·주간 스트립(앱) + 다가오는 일정. */
export default function Calendar() {
  const [searchParams, setSearchParams] = useSearchParams()
  const region = searchParams.get('region') || undefined
  const scope = (searchParams.get('scope') as RegionScope) || (region ? undefined : 'WATCH')
  const typeGroups = (searchParams.get('types')?.split(',').filter(Boolean) ?? []) as TypeGroupKey[]
  const [sheetOpen, setSheetOpen] = useState(false)

  const [sel, setSel] = useState<Date>(TODAY)
  const y = sel.getFullYear()
  const m = sel.getMonth() + 1
  const daysInMonth = new Date(y, m, 0).getDate()
  const monthRange = { from: `${y}-${pad(m)}-01`, to: `${y}-${pad(m)}-${pad(daysInMonth)}`, label: `${m}월` }

  const { data, isLoading, isError, refetch } = useCalendar({
    from: monthRange.from,
    to: monthRange.to,
    types: typeGroups.length > 0 ? groupsToTypes(typeGroups) : undefined,
    region,
    scope: region ? undefined : scope,
  })

  const patchParams = (patch: Record<string, string | null>) => {
    const next = new URLSearchParams(searchParams)
    for (const [k, v] of Object.entries(patch)) {
      if (v == null) next.delete(k)
      else next.set(k, v)
    }
    setSearchParams(next, { replace: true })
  }

  const display = buildDisplay(data ?? [])
  const activeRegionLabel = region ?? SCOPES.find((s) => s.value === scope)?.label ?? '관심지역만'

  // 월 그리드 도트 (이벤트 유형 색, 일별 최대 3)
  const dotsByDay = new Map<number, Set<string>>()
  for (const it of display) {
    const day = Number(it.eventDate.slice(8, 10))
    if (!dotsByDay.has(day)) dotsByDay.set(day, new Set())
    dotsByDay.get(day)!.add(EVENT_COLOR[it.eventType] ?? 'var(--color-muted)')
  }

  const selISO = toISO(sel)
  // 다가오는 일정: 선택일부터, 날짜별 그룹
  const upcoming = display
    .filter((it) => it.eventDate >= selISO)
    .sort((a, b) => a.eventDate.localeCompare(b.eventDate))
  const groups: { date: string; items: DisplayEvent[] }[] = []
  for (const it of upcoming) {
    const last = groups[groups.length - 1]
    if (last && last.date === it.eventDate) last.items.push(it)
    else groups.push({ date: it.eventDate, items: [it] })
  }

  const offset = new Date(y, m - 1, 1).getDay()
  const weekStart = addDays(sel, -sel.getDay())

  const dayCell = (d: Date, compact: boolean) => {
    const iso = toISO(d)
    const inMonth = d.getMonth() + 1 === m
    const isSel = iso === selISO
    const isToday = iso === TODAY_ISO
    const dots = inMonth ? [...(dotsByDay.get(d.getDate()) ?? [])].slice(0, 3) : []
    return (
      <button
        key={iso}
        type="button"
        onClick={() => setSel(new Date(d))}
        className={cx(
          'flex flex-col items-center justify-center gap-[3px] rounded-inner border font-mono text-[13px] font-semibold transition',
          compact ? 'h-[52px]' : 'h-[64px]',
          isSel
            ? 'border-lime/45 bg-lime-tint text-lime'
            : isToday
              ? 'border-lime border-[1.5px] text-ink'
              : inMonth
                ? 'border-transparent text-muted hover:bg-surface-2'
                : 'border-transparent text-track',
        )}
      >
        <span>{d.getDate()}</span>
        <span className="flex h-1 gap-0.5">
          {dots.map((c) => (
            <span key={c} className="h-1 w-1 rounded-full" style={{ background: c }} />
          ))}
        </span>
      </button>
    )
  }

  const monthNav = (delta: number) => {
    const nd = new Date(y, m - 1 + delta, 1)
    setSel(nd.getMonth() === TODAY.getMonth() && nd.getFullYear() === TODAY.getFullYear() ? TODAY : nd)
  }

  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-baseline justify-between gap-3">
        <h1 className="flex items-baseline gap-2 text-[22px] font-extrabold tracking-tight">
          캘린더 <span className="font-mono text-sm font-semibold text-faint">{y}.{pad(m)}</span>
        </h1>
        <span className="rounded-btn bg-surface-2 px-2.5 py-1 font-mono text-[11px] font-semibold text-lime">
          {activeRegionLabel}
        </span>
      </div>

      {/* 지역범위 4단 (F3/F6) */}
      <div className="flex gap-2 overflow-x-auto pb-0.5">
        {SCOPES.map((s) => (
          <FilterChip
            key={s.value}
            selected={!region && scope === s.value}
            onClick={() => patchParams({ scope: s.value, region: null })}
            className="shrink-0"
          >
            {s.label}
          </FilterChip>
        ))}
        {region && (
          <FilterChip selected onClick={() => patchParams({ region: null })} className="shrink-0">
            {region} ✕
          </FilterChip>
        )}
      </div>

      {/* 일정 유형 퀵 칩 (W4) + 필터 버튼 (F3/F6) */}
      <div className="flex items-center gap-2 overflow-x-auto pb-0.5">
        {QUICK_TYPE_CHIPS.map((t) => (
          <FilterChip
            key={t.label}
            selected={t.keys.length === typeGroups.length && t.keys.every((k) => typeGroups.includes(k))}
            onClick={() => patchParams({ types: t.keys.join(',') || null })}
            className="shrink-0"
          >
            {t.label}
          </FilterChip>
        ))}
        <button
          type="button"
          onClick={() => setSheetOpen(true)}
          className={cx(
            'ml-auto flex shrink-0 items-center gap-1.5 rounded-btn border px-3 py-1.5 text-xs font-bold transition',
            typeGroups.length > 0 ? 'border-lime/40 bg-lime-tint text-lime' : 'border-line-input bg-surface-2 text-muted',
          )}
        >
          <SlidersHorizontal size={13} strokeWidth={2} />
          필터
        </button>
      </div>

      <div className="flex flex-col gap-4 lg:grid lg:grid-cols-[1fr_400px] lg:items-start lg:gap-7">
        {/* 월 그리드 (웹) / 주간 스트립 (앱) */}
        <div className="rounded-card border border-line-card bg-surface p-4">
          <div className="mb-3.5 flex items-center justify-between">
            <button
              type="button"
              onClick={() => monthNav(-1)}
              aria-label="이전 달"
              className="flex h-[30px] w-[30px] items-center justify-center rounded-btn bg-surface-2 text-muted transition hover:bg-surface-3"
            >
              <ChevronLeft size={15} strokeWidth={2} />
            </button>
            <span className="text-base font-extrabold">
              {y}년 {m}월
            </span>
            <button
              type="button"
              onClick={() => monthNav(1)}
              aria-label="다음 달"
              className="flex h-[30px] w-[30px] items-center justify-center rounded-btn bg-surface-2 text-muted transition hover:bg-surface-3"
            >
              <ChevronRight size={15} strokeWidth={2} />
            </button>
          </div>

          <div className="mb-1.5 grid grid-cols-7">
            {WEEK.map((w, i) => (
              <div
                key={w}
                className={cx(
                  'text-center text-[11px] font-semibold',
                  i === 0 ? 'text-down' : i === 6 ? 'text-chart-2' : 'text-faint',
                )}
              >
                {w}
              </div>
            ))}
          </div>

          {/* 주간 스트립 (M5, lg 미만) */}
          <div className="grid grid-cols-7 gap-[7px] lg:hidden">
            {Array.from({ length: 7 }).map((_, i) => dayCell(addDays(weekStart, i), true))}
          </div>

          {/* 월 그리드 (W4, lg 이상) */}
          <div className="hidden grid-cols-7 gap-0.5 lg:grid">
            {Array.from({ length: offset }).map((_, i) => (
              <div key={`b${i}`} className="h-[64px]" />
            ))}
            {Array.from({ length: daysInMonth }).map((_, i) => dayCell(new Date(y, m - 1, i + 1), false))}
          </div>

          <div className="mt-3.5 flex flex-wrap gap-x-4 gap-y-1.5 border-t border-line pt-3">
            {LEGEND.map((l) => (
              <div key={l.label} className="flex items-center gap-1.5">
                <span className="h-[7px] w-[7px] rounded-full" style={{ background: l.color }} />
                <span className="text-[11px] text-muted">{l.label}</span>
              </div>
            ))}
          </div>
        </div>

        {/* 다가오는 일정 */}
        <div className="flex flex-col gap-4">
          {isLoading && (
            <LoadingSwitch
              skeleton={
                <div className="flex flex-col gap-2">
                  <Skeleton className="h-[88px] rounded-card" />
                  <Skeleton className="h-[88px] rounded-card" />
                  <Skeleton className="h-[88px] rounded-card" />
                </div>
              }
            />
          )}
          {isError && (
            <ErrorState icon={<CalendarX2 />} title="캘린더를 불러오지 못했어요" onRetry={() => refetch()} />
          )}
          {!isLoading && !isError && groups.length === 0 && (
            <EmptyState
              icon={<CalendarX2 />}
              title="예정된 일정이 없어요"
              description={
                scope === 'WATCH' && !region
                  ? '지역범위를 넓히거나 다른 달을 확인해 보세요'
                  : '다른 달을 확인해 보세요'
              }
            />
          )}
          {groups.map((g) => (
            <div key={g.date} className="flex flex-col gap-2.5">
              <div className="flex items-center gap-2 px-0.5">
                <span className={cx('text-sm font-bold', dateDividerColor(g.date))}>{dateDividerText(g.date)}</span>
                <span className="h-px flex-1 bg-line" />
              </div>
              <ul className="flex flex-col gap-2.5">
                {g.items.map((c) => (
                  <li key={c.eventId}>
                    <EventCard c={c} />
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      </div>

      {sheetOpen && (
        <CalendarFilterSheet
          initial={{ groups: typeGroups, scope }}
          month={monthRange}
          region={region}
          onApply={(v) => {
            patchParams({ types: v.groups.join(',') || null, scope: v.scope, region: null })
            setSheetOpen(false)
          }}
          onClose={() => setSheetOpen(false)}
        />
      )}
    </div>
  )
}
