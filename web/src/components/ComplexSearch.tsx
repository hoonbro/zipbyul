import { useEffect, useMemo, useState, type ReactNode } from 'react'
import { useNavigate } from 'react-router-dom'
import { Building2, Search, Star } from 'lucide-react'
import { cx, EmptyState, FilterChip, Spinner } from './ui'
import {
  useAddWatchComplex,
  useComplexSearch,
  usePreferences,
  useRemoveWatchComplex,
  useWatchComplexes,
} from '../lib/hooks'
import type { ComplexSearchItem } from '../lib/types'

const RECENT_KEY = 'zb_recent_complex'

function loadRecent(): string[] {
  try {
    const raw = localStorage.getItem(RECENT_KEY)
    return raw ? (JSON.parse(raw) as string[]) : []
  } catch {
    return []
  }
}

function pushRecent(term: string) {
  const t = term.trim()
  if (!t) return
  const next = [t, ...loadRecent().filter((x) => x !== t)].slice(0, 6)
  localStorage.setItem(RECENT_KEY, JSON.stringify(next))
}

function fmtMd(iso: string): string {
  const m = /-(\d{2})-(\d{2})$/.exec(iso)
  return m ? `${Number(m[1])}/${Number(m[2])}` : iso
}

function fmtEokManwon(manwon: number): string {
  if (manwon < 10000) return `${manwon.toLocaleString()}만`
  const v = manwon / 10000
  return `${Number.isInteger(v) ? v : v.toFixed(1)}억`
}

function ddayOf(applyEnd: string | null | undefined): number | null {
  if (!applyEnd) return null
  const end = new Date(`${applyEnd}T23:59:59`)
  return Math.ceil((end.getTime() - Date.now()) / 86_400_000)
}

/** 검색어 일치 부분을 라임으로 강조 (C1/C2 하이라이트). */
function Highlight({ text, term }: { text: string; term: string }) {
  const t = term.trim()
  if (!t) return <>{text}</>
  const idx = text.toLowerCase().indexOf(t.toLowerCase())
  if (idx < 0) return <>{text}</>
  return (
    <>
      {text.slice(0, idx)}
      <b className="text-lime">{text.slice(idx, idx + t.length)}</b>
      {text.slice(idx + t.length)}
    </>
  )
}

function ResultRow({
  item,
  watched,
  term,
  onOpen,
  onToggle,
}: {
  item: ComplexSearchItem
  watched: boolean
  term: string
  onOpen: () => void
  onToggle: () => void
}) {
  const dday = ddayOf(item.activeAnnouncement?.applyEnd)
  const activeLabel =
    item.activeAnnouncement && dday != null && dday >= 0
      ? `공고 D-${dday === 0 ? 'day' : dday}`
      : item.activeAnnouncement
        ? '공고 진행중'
        : null
  return (
    <li>
      <div
        className={cx(
          'flex w-full items-center gap-3 rounded-inner border px-4 py-3.5 transition',
          watched ? 'border-lime/30 bg-surface-2' : 'border-line-card bg-surface hover:bg-surface-2',
        )}
      >
        <button type="button" onClick={onOpen} className="min-w-0 flex-1 text-left">
          <p className="truncate text-sm font-extrabold text-ink">
            <Highlight text={item.displayName} term={term} />
          </p>
          <p className="mt-0.5 truncate text-[11px] text-faint">
            {[item.guName, item.dongName].filter(Boolean).join(' ')}
            {item.buildYear != null && ` · ${item.buildYear}년`} · 거래 {item.transactionCount}건
            {item.latestSalePriceManwon != null
              ? ` · 최근 매매 ${fmtEokManwon(item.latestSalePriceManwon)}`
              : item.lastContractDate
                ? ` · 최근 ${fmtMd(item.lastContractDate)}`
                : ''}
          </p>
        </button>
        {activeLabel && (
          <span className="hidden shrink-0 rounded-tag bg-warn/13 px-2 py-1 text-[10px] font-extrabold text-warn sm:inline-flex">
            {activeLabel}
          </span>
        )}
        <button
          type="button"
          aria-pressed={watched}
          aria-label={`${item.displayName} ${watched ? '관심단지 해제' : '관심단지 추가'}`}
          onClick={onToggle}
          className={cx(
            'flex shrink-0 items-center gap-1.5 rounded-btn border px-2.5 py-2 text-[11px] font-extrabold transition',
            watched
              ? 'border-lime/35 bg-lime-tint text-lime'
              : 'border-line-input bg-surface-2 text-muted hover:border-lime/35 hover:text-lime',
          )}
        >
          <Star size={15} className={cx(watched && 'fill-lime')} />
          <span className="hidden sm:inline">{watched ? '관심' : '추가'}</span>
        </button>
      </div>
    </li>
  )
}

/** C1/C2 단지 검색 오버레이 — 앱 풀시트/웹 중앙 모달. 전체 검색·관심 구 필터·최근검색·관심 토글. */
export function ComplexSearch({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate()
  const prefs = usePreferences()
  const watched = useWatchComplexes()
  const add = useAddWatchComplex()
  const remove = useRemoveWatchComplex()

  const [gu, setGu] = useState<string | null>(null)
  const [query, setQuery] = useState('')
  const [debouncedQuery, setDebouncedQuery] = useState('')
  const [recent, setRecent] = useState<string[]>(loadRecent)

  const gus = useMemo(
    () => [...new Set((prefs.data?.watchRegions ?? []).map((r) => r.guName))],
    [prefs.data],
  )
  const watchedKeys = useMemo(
    () => new Set((watched.data ?? []).map((c) => `${c.guName}|${c.complexNorm}`)),
    [watched.data],
  )

  useEffect(() => {
    const timer = window.setTimeout(() => setDebouncedQuery(query), 250)
    return () => window.clearTimeout(timer)
  }, [query])

  const selectedGu = gu
  const search = useComplexSearch(selectedGu, debouncedQuery)

  const term = query.trim()
  const items = search.data?.items ?? []
  const suggestions = search.data?.suggestions ?? []
  const active = term.length >= 2

  const toggle = (item: ComplexSearchItem) => {
    const key = `${item.guName}|${item.complexNorm}`
    if (watchedKeys.has(key)) {
      remove.mutate({ guName: item.guName, complexNorm: item.complexNorm })
    } else {
      add.mutate({ guName: item.guName, complexNorm: item.complexNorm, displayName: item.displayName })
      pushRecent(item.displayName)
      setRecent(loadRecent())
    }
  }
  const openDetail = (item: ComplexSearchItem) => {
    pushRecent(item.displayName)
    setRecent(loadRecent())
    onClose()
    navigate(
      `/complex?gu=${encodeURIComponent(item.guName)}&norm=${encodeURIComponent(item.complexNorm)}&name=${encodeURIComponent(item.displayName)}`,
    )
  }

  return (
    <SearchShell onClose={onClose}>
      <div className="flex items-center gap-2.5">
        <div className="flex flex-1 items-center gap-2 rounded-inner border border-lime/45 bg-bg px-3.5 py-3">
          <Search size={16} className="shrink-0 text-lime" />
          <input
            autoFocus
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && term) {
                pushRecent(term)
                setRecent(loadRecent())
              }
            }}
            placeholder="단지명 두 글자 이상"
            className="min-w-0 flex-1 bg-transparent text-sm text-ink caret-lime outline-none placeholder:text-ghost"
          />
        </div>
        <button type="button" onClick={onClose} className="shrink-0 text-sm font-bold text-muted">
          취소
        </button>
      </div>

      <div className="mt-3 flex flex-wrap items-center gap-2">
        <FilterChip selected={selectedGu === null} onClick={() => setGu(null)}>
          전체 지역
        </FilterChip>
        {gus.map((g) => (
          <FilterChip key={g} selected={selectedGu === g} onClick={() => setGu(g)}>
            {g}
          </FilterChip>
        ))}
        {active && (
          <span className="ml-auto font-mono text-[11px] text-faint">
            <b className="font-bold text-lime">{items.length}</b>개 단지
          </span>
        )}
      </div>

      <div className="mt-4 min-h-[180px]">
        {!active && recent.length > 0 && (
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-[11px] font-bold text-faint">최근 검색</span>
            {recent.map((r) => (
              <button
                key={r}
                type="button"
                onClick={() => setQuery(r)}
                className="rounded-full border border-line-input bg-surface-2 px-3 py-1.5 text-[11px] text-muted transition hover:bg-surface-3"
              >
                {r}
              </button>
            ))}
          </div>
        )}
        {!active && recent.length === 0 && (
          <p className="pt-6 text-center text-xs text-faint">
            지역과 관계없이 단지명 두 글자 이상을 입력해 주세요
          </p>
        )}

        {active && search.isLoading && (
          <div className="flex justify-center py-10">
            <Spinner />
          </div>
        )}

        {active && !search.isLoading && items.length > 0 && (
          <ul className="flex flex-col gap-2">
            {items.map((item) => (
              <ResultRow
                key={`${item.guName}|${item.complexNorm}`}
                item={item}
                watched={watchedKeys.has(`${item.guName}|${item.complexNorm}`)}
                term={term}
                onOpen={() => openDetail(item)}
                onToggle={() => toggle(item)}
              />
            ))}
          </ul>
        )}

        {active && !search.isLoading && recent.length > 0 && (
          <RecentTerms recent={recent} onPick={(r) => setQuery(r)} className="mt-4" />
        )}

        {active && !search.isLoading && items.length === 0 && (
          <EmptyState
            icon={<Building2 />}
            title={term ? `'${term}' 단지를 찾지 못했어요` : '검색 결과가 없어요'}
            description="단지명은 실거래 신고 기준 명칭으로 검색됩니다. 줄임말 대신 정식 명칭 일부로 시도해 보세요."
            action={
              suggestions.length > 0 ? (
                <div className="flex flex-col items-center gap-2">
                  <span className="text-[11px] text-faint">혹시 이 단지인가요?</span>
                  <div className="flex flex-wrap justify-center gap-2">
                    {suggestions.map((s) => (
                      <button
                        key={`${s.guName}|${s.complexNorm}`}
                        type="button"
                        onClick={() => {
                          pushRecent(s.displayName)
                          setRecent(loadRecent())
                          setQuery(s.displayName)
                        }}
                        className="rounded-full border border-lime/30 bg-surface-2 px-3.5 py-2 text-xs font-bold text-lime transition hover:bg-surface-3"
                      >
                        {s.displayName}
                      </button>
                    ))}
                  </div>
                </div>
              ) : undefined
            }
          />
        )}
      </div>

      <p className="mt-4 flex items-center gap-2 border-t border-line pt-3 text-[11px] text-faint">
        <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-up" />
        같은 자치구·정규화 단지명은 하나로 표시 · 동명이단지는 주소 데이터 보강 전까지 구분되지 않습니다
      </p>
    </SearchShell>
  )
}

function RecentTerms({
  recent,
  onPick,
  className,
}: {
  recent: string[]
  onPick: (term: string) => void
  className?: string
}) {
  return (
    <div className={cx('flex flex-wrap items-center gap-2', className)}>
      <span className="text-[11px] font-bold text-faint">최근 검색</span>
      {recent.map((r) => (
        <button
          key={r}
          type="button"
          onClick={() => onPick(r)}
          className="rounded-full border border-line-input bg-surface-2 px-3 py-1.5 text-[11px] text-muted transition hover:bg-surface-3"
        >
          {r}
        </button>
      ))}
    </div>
  )
}

function SearchShell({ onClose, children }: { onClose: () => void; children: ReactNode }) {
  return (
    <div
      className="fixed inset-0 z-50 flex items-end justify-center bg-black/60 lg:items-center"
      onClick={onClose}
    >
      <div
        className="max-h-[90vh] w-full overflow-y-auto rounded-t-card border-t border-line-float bg-surface px-5 pb-8 pt-3 [scrollbar-width:none] lg:max-h-[80vh] lg:max-w-[560px] lg:rounded-card lg:border lg:pb-6"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="mx-auto mb-4 h-1 w-10 rounded-full bg-line-float lg:hidden" />
        {children}
      </div>
    </div>
  )
}
