import { useMemo, useState } from 'react'
import { Search, X } from 'lucide-react'
import { cx, Input } from './ui'
import { useRegionGroups } from '../lib/hooks'
import type { RegionGroupRegion } from '../lib/types'

const MAX_DEFAULT = 3
const PREVIEW_COUNT = 12

interface RegionPickerProps {
  /** 선택된 gu_name 목록 (선택 순서 = 우선순위) */
  selected: string[]
  onChange: (next: string[]) => void
  max?: number
}

/** RG1/RG2 지역 선택 — 검색 우선 + 시/도 탭, 최대 3개, 인천 준비중. */
export function RegionPicker({ selected, onChange, max = MAX_DEFAULT }: RegionPickerProps) {
  const { data, isLoading } = useRegionGroups()
  const [query, setQuery] = useState('')
  const [activeSido, setActiveSido] = useState('11')
  const [expanded, setExpanded] = useState(false)

  const regionsByGu = useMemo(() => {
    const m = new Map<string, RegionGroupRegion & { sidoName: string }>()
    for (const s of data?.sidos ?? []) {
      for (const r of s.regions) m.set(r.guName, { ...r, sidoName: s.sidoName })
    }
    return m
  }, [data])

  const atMax = selected.length >= max
  const q = query.trim()

  const toggle = (guName: string) => {
    if (selected.includes(guName)) onChange(selected.filter((g) => g !== guName))
    else if (!atMax) onChange([...selected, guName])
  }

  // 검색: 전체 시/도에서 부분 일치
  const searchResults = q
    ? [...regionsByGu.values()].filter((r) => r.guName.includes(q)).slice(0, 20)
    : []

  const activeGroup = data?.sidos.find((s) => s.sidoCode === activeSido)
  // 공고·실거래가 많은 순으로 먼저
  const sortedRegions = useMemo(() => {
    const list = [...(activeGroup?.regions ?? [])]
    return list.sort(
      (a, b) => b.announcementCount + b.transactionCount - (a.announcementCount + a.transactionCount),
    )
  }, [activeGroup])
  const visibleRegions = expanded ? sortedRegions : sortedRegions.slice(0, PREVIEW_COUNT)

  if (isLoading) {
    return <p className="py-6 text-center text-xs text-faint">지역 목록 불러오는 중…</p>
  }

  return (
    <div className="flex flex-col gap-4">
      {/* 검색 */}
      <div className="relative">
        <Search size={15} strokeWidth={1.8} className="absolute left-3 top-1/2 -translate-y-1/2 text-ghost" />
        <Input
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="동네 이름으로 바로 검색 · 예) 분당, 마포"
          className="pl-9"
        />
      </div>

      {/* 선택된 지역 */}
      <div className="flex flex-col gap-1.5">
        {selected.map((guName) => {
          const r = regionsByGu.get(guName)
          return (
            <div
              key={guName}
              className="flex items-center gap-2.5 rounded-inner border border-lime/35 bg-lime-tint px-3 py-2.5"
            >
              <span className="shrink-0 rounded-tag bg-lime px-1.5 py-0.5 text-[10px] font-extrabold text-on-lime">
                {r?.sidoName ?? ''}
              </span>
              <span className="min-w-0 flex-1 truncate text-sm font-extrabold text-ink">{guName}</span>
              {r && (
                <span className="shrink-0 font-mono text-[11px] font-medium text-muted">
                  공고 {r.announcementCount} · 실거래 {r.transactionCount}
                </span>
              )}
              <button
                type="button"
                aria-label={`${guName} 제거`}
                onClick={() => toggle(guName)}
                className="shrink-0 text-muted transition hover:text-ink"
              >
                <X size={14} strokeWidth={2} />
              </button>
            </div>
          )
        })}
        {!atMax && (
          <p className="rounded-inner border border-dashed border-line-float px-3 py-2.5 text-center text-xs text-faint">
            {max - selected.length}개 더 추가할 수 있어요
          </p>
        )}
      </div>

      {/* 검색 결과 */}
      {q && (
        <div className="flex flex-col gap-1">
          {searchResults.length === 0 && <p className="py-3 text-center text-xs text-faint">검색 결과가 없어요</p>}
          {searchResults.map((r) => {
            const on = selected.includes(r.guName)
            return (
              <button
                key={r.guName}
                type="button"
                disabled={!on && atMax}
                onClick={() => { toggle(r.guName); setQuery('') }}
                className={cx(
                  'flex items-center gap-2.5 rounded-inner border px-3 py-2.5 text-left transition disabled:opacity-35',
                  on ? 'border-lime/45 bg-lime-tint' : 'border-line-card bg-surface hover:bg-surface-2',
                )}
              >
                <span className="text-xs font-bold text-muted">{r.sidoName}</span>
                <span className="flex-1 text-sm font-bold text-ink">{r.guName}</span>
                <span className="font-mono text-[11px] text-faint">
                  공고 {r.announcementCount} · 실거래 {r.transactionCount}
                </span>
              </button>
            )
          })}
        </div>
      )}

      {/* 시/도 탭 + 지역 그리드 */}
      {!q && (
        <>
          <div className="flex gap-2">
            {data?.sidos.map((s) => {
              const count = s.regions.filter((r) => selected.includes(r.guName)).length
              const on = activeSido === s.sidoCode
              return (
                <button
                  key={s.sidoCode}
                  type="button"
                  onClick={() => { setActiveSido(s.sidoCode); setExpanded(false) }}
                  className={cx(
                    'rounded-full border px-3.5 py-2 text-xs transition',
                    on
                      ? 'border-transparent bg-lime font-extrabold text-on-lime'
                      : 'border-line-input bg-surface-2 font-bold text-muted hover:bg-surface-3',
                  )}
                >
                  {s.sidoName}
                  {count > 0 && <span className="ml-1 font-mono">{count}</span>}
                </button>
              )
            })}
            <span className="flex items-center rounded-full border border-dashed border-line-input px-3.5 py-2 text-xs font-bold text-track">
              인천 · 준비중
            </span>
          </div>

          {activeGroup && (
            <div>
              <p className="mb-2 text-[11px] text-faint">
                {activeGroup.sidoName} · {activeGroup.regions.length}개 시·군·구 — 공고·실거래가 많은 순
              </p>
              <div className="flex flex-wrap gap-2">
                {visibleRegions.map((r) => {
                  const on = selected.includes(r.guName)
                  return (
                    <button
                      key={r.guName}
                      type="button"
                      disabled={!on && atMax}
                      onClick={() => toggle(r.guName)}
                      className={cx(
                        'rounded-full border px-3.5 py-2 text-xs transition active:scale-[.97] disabled:opacity-35',
                        on
                          ? 'border-transparent bg-lime font-extrabold text-on-lime'
                          : 'border-line-input bg-surface-2 font-bold text-muted hover:bg-surface-3',
                      )}
                    >
                      {r.guName}
                      {on && ' ✓'}
                    </button>
                  )
                })}
              </div>
              {!expanded && sortedRegions.length > PREVIEW_COUNT && (
                <button
                  type="button"
                  onClick={() => setExpanded(true)}
                  className="mt-2.5 w-full rounded-inner border border-dashed border-line-input py-2 text-xs font-bold text-faint transition hover:text-muted"
                >
                  {sortedRegions.length - PREVIEW_COUNT}개 더보기 ▾
                </button>
              )}
            </div>
          )}
        </>
      )}

      <p className="rounded-inner bg-white/[0.03] px-3 py-2.5 text-[11px] leading-[1.55] text-faint">
        시/도가 달라도 합산 최대 {max}개. 관심지역은 홈 요약 · 공고/실거래 기본 필터 · 알림 대상에 함께
        적용됩니다.
      </p>
    </div>
  )
}
