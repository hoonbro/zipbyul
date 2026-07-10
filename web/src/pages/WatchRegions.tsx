import { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { Plus, X } from 'lucide-react'
import { ComplexSearch } from '../components/ComplexSearch'
import { RegionPicker } from '../components/RegionPicker'
import { Button, cx, FilterChip, Skeleton, Toggle } from '../components/ui'
import { ALERT_LEVELS, INTEREST_TYPES } from '../lib/constants'
import {
  usePreferences,
  useRemoveWatchComplex,
  useSavePreferences,
  useUpdateWatchComplexAlert,
  useWatchComplexes,
  useWatchSummary,
} from '../lib/hooks'
import type { Preferences } from '../lib/types'

/** W7/M8 관심지역 움직임 요약 + G1/G2 통합 관리(지역·단지·유형) 편집. */
export default function WatchRegions() {
  const [searchParams] = useSearchParams()
  const editMode = searchParams.get('mode') === 'edit' || searchParams.get('tab') === 'complex'
  const prefs = usePreferences()

  return (
    <div className="flex max-w-2xl flex-col gap-5">
      <div className="flex items-center justify-between">
        <h1 className="text-[22px] font-extrabold tracking-tight">
          {editMode ? '관심지역 · 단지' : '관심지역 움직임'}
        </h1>
        <Link to={editMode ? '/watch' : '/watch?mode=edit'} className="text-xs font-bold text-faint">
          {editMode ? '요약 보기 ›' : '관리 ›'}
        </Link>
      </div>

      {editMode ? (
        prefs.data ? (
          <InterestManager prefs={prefs.data} />
        ) : (
          <Skeleton className="h-96 rounded-card" />
        )
      ) : (
        <SummaryView prefs={prefs} />
      )}
    </div>
  )
}

const SUMMARY_PREVIEW = 6

function SummaryView({ prefs }: { prefs: ReturnType<typeof usePreferences> }) {
  const summary = useWatchSummary()
  const [showAll, setShowAll] = useState(false)

  const items = summary.data ?? []
  const visible = showAll ? items : items.slice(0, SUMMARY_PREVIEW)

  return (
    <div className="flex flex-col gap-6">
      <SettingsSummary prefs={prefs.data} loading={prefs.isLoading} />

      <section>
        <div className="mb-3 flex items-center justify-between">
          <h2 className="text-base font-extrabold tracking-tight">지역별 움직임</h2>
          <Link to="/watch?mode=edit" className="text-xs font-bold text-faint">
            편집 ›
          </Link>
        </div>
        {summary.isLoading && (
          <div className="flex flex-col gap-2.5">
            <Skeleton className="h-[120px] rounded-card" />
            <Skeleton className="h-[120px] rounded-card" />
          </div>
        )}
        {summary.data && items.length === 0 && (
          <p className="text-sm text-faint">선택한 관심지역이 없어요.</p>
        )}
        <ul className="flex flex-col gap-2.5">
          {visible.map((r) => (
            <li key={r.regionName} className="rounded-card border border-line-card bg-surface px-4 py-3.5">
              <div className="mb-3 flex items-center gap-2">
                {r.sidoName && (
                  <span className="rounded-tag bg-lime px-1.5 py-0.5 text-[10px] font-extrabold text-on-lime">
                    {r.sidoName}
                  </span>
                )}
                <span className="text-base font-extrabold">{r.regionName}</span>
              </div>
              <div className="grid grid-cols-3 gap-2">
                <StatLink
                  to={`/announcements?${new URLSearchParams({ regions: r.regionName, status: 'OPEN' })}`}
                  v={r.announcementCount}
                  k="공고"
                  cls="text-chart-2"
                />
                <StatLink
                  to={regionPath('/calendar', r.regionName, { type: 'APPLICATION_DEADLINE' })}
                  v={r.deadlineCount}
                  k="마감임박"
                  cls="text-warn"
                />
                <StatLink
                  to={regionPath('/transactions', r.regionName, { recentDays: '7' })}
                  v={r.recentTransactionCount}
                  k="실거래"
                  cls="text-lime"
                />
              </div>
            </li>
          ))}
        </ul>
        {items.length > SUMMARY_PREVIEW && (
          <button
            type="button"
            onClick={() => setShowAll((s) => !s)}
            className="mt-2.5 w-full rounded-inner border border-line-input py-2.5 text-xs font-bold text-faint"
          >
            {showAll ? '접기 ▴' : `전체 ${items.length}개 보기 ▾`}
          </button>
        )}
      </section>
    </div>
  )
}

/** G1/G2 관심 관리 — 관심지역 + 관심단지 + 관심유형 통합. 단지 추가는 검색 오버레이. */
function InterestManager({ prefs }: { prefs: Preferences }) {
  const save = useSavePreferences()
  const watched = useWatchComplexes()
  const remove = useRemoveWatchComplex()
  const updateAlert = useUpdateWatchComplexAlert()

  const [regions, setRegions] = useState<string[]>(() => [
    ...new Set(prefs.watchRegions.map((r) => r.guName)),
  ])
  const [interests, setInterests] = useState<string[]>(prefs.interestTypes)
  const [searchOpen, setSearchOpen] = useState(false)

  const toggleInterest = (code: string) =>
    setInterests((s) => (s.includes(code) ? s.filter((v) => v !== code) : [...s, code]))

  const submit = () =>
    save.mutate({
      alertLevel: prefs.alertLevel,
      interestTypes: interests,
      watchRegions: regions.map((guName) => ({ guName, bjdCode: null })),
      txAlertOptin: prefs.txAlertOptin,
      dailyDigestEnabled: prefs.dailyDigestEnabled,
      dailyDigestTime: prefs.dailyDigestTime,
      dndStart: prefs.dndStart,
      dndEnd: prefs.dndEnd,
    })

  const complexes = watched.data ?? []

  return (
    <div className="flex flex-col gap-7">
      {/* 관심지역 */}
      <section>
        <SectionLabel
          title="관심지역"
          count={`${regions.length}/3`}
          desc="홈 요약 · 공고/실거래 기본 필터 · 알림 대상에 적용"
        />
        <RegionPicker selected={regions} onChange={setRegions} />
      </section>

      {/* 관심단지 */}
      <section>
        <SectionLabel
          title="관심단지"
          count={`${complexes.length}개`}
          desc="단지별 새 실거래 알림. 설정의 ‘실거래 즉시 알림’은 마스터 스위치로 함께 적용돼요"
        />
        {watched.isLoading ? (
          <Skeleton className="mt-2 h-20 rounded-card" />
        ) : complexes.length === 0 ? (
          <p className="rounded-inner border border-dashed border-line-input px-4 py-3 text-center text-xs text-faint">
            관심단지를 추가하면 이곳에서 새 실거래 알림을 관리할 수 있어요.
          </p>
        ) : (
          <ul className="flex flex-col gap-2">
            {complexes.map((c) => (
              <li
                key={`${c.guName}|${c.complexNorm}`}
                className="flex items-center gap-3 rounded-inner border border-line-card bg-surface px-4 py-3.5"
              >
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-bold text-ink">{c.displayName}</p>
                  <p className="mt-0.5 truncate text-[11px] text-faint">
                    {c.guName} · 최근거래 {c.recentTransactionCount}건 · 최근매매{' '}
                    {formatEok(c.latestSalePriceManwon)}
                  </p>
                </div>
                <Toggle
                  checked={c.txAlertEnabled}
                  disabled={updateAlert.isPending}
                  onChange={(enabled) =>
                    updateAlert.mutate({
                      guName: c.guName,
                      complexNorm: c.complexNorm,
                      txAlertEnabled: enabled,
                    })
                  }
                  aria-label={`${c.displayName} 새 실거래 알림`}
                />
                <button
                  type="button"
                  aria-label={`${c.displayName} 관심단지 삭제`}
                  onClick={() => remove.mutate({ guName: c.guName, complexNorm: c.complexNorm })}
                  className="shrink-0 text-track transition hover:text-down"
                >
                  <X size={16} />
                </button>
              </li>
            ))}
          </ul>
        )}
        <button
          type="button"
          onClick={() => setSearchOpen(true)}
          className="mt-2 flex w-full items-center justify-center gap-1.5 rounded-inner border border-dashed border-line-input py-3 text-xs font-bold text-muted transition hover:bg-surface-2"
        >
          <Plus size={14} /> 단지 추가
        </button>
      </section>

      {/* 관심 유형 */}
      <section>
        <SectionLabel title="관심 유형" desc="고른 유형의 공고·일정을 우선 보여드려요" />
        <div className="flex flex-wrap gap-2">
          {INTEREST_TYPES.map((t) => (
            <FilterChip
              key={t.code}
              selected={interests.includes(t.code)}
              disabled={!t.available}
              onClick={() => toggleInterest(t.code)}
            >
              {t.label}
            </FilterChip>
          ))}
        </div>
      </section>

      <Button
        className="h-12 w-full"
        disabled={save.isPending || regions.length === 0}
        onClick={submit}
      >
        {save.isPending ? '저장 중…' : '변경사항 저장'}
      </Button>
      {save.isSuccess && <p className="text-center text-xs text-lime">저장됐어요</p>}
      {save.isError && <p className="text-center text-xs text-down">저장에 실패했어요</p>}

      {searchOpen && <ComplexSearch onClose={() => setSearchOpen(false)} />}
    </div>
  )
}

function SectionLabel({ title, count, desc }: { title: string; count?: string; desc?: string }) {
  return (
    <div className="mb-3">
      <div className="flex items-baseline gap-2">
        <h2 className="text-base font-extrabold tracking-tight">{title}</h2>
        {count && <span className="font-mono text-xs font-semibold text-lime">{count}</span>}
      </div>
      {desc && <p className="mt-1 text-[11px] text-faint">{desc}</p>}
    </div>
  )
}

function regionPath(path: string, regionName: string, extra: Record<string, string>) {
  const qs = new URLSearchParams({ region: regionName, ...extra })
  return `${path}?${qs.toString()}`
}

function SettingsSummary({ prefs, loading }: { prefs: Preferences | undefined; loading: boolean }) {
  if (loading) return <Skeleton className="h-[132px] rounded-card" />
  if (!prefs) return null

  const regions = [...new Set(prefs.watchRegions.map((r) => r.guName))]
  const alertLabel = ALERT_LEVELS.find((a) => a.code === prefs.alertLevel)?.label ?? prefs.alertLevel
  const labels = prefs.interestTypes.map((code) => INTEREST_TYPES.find((t) => t.code === code)?.label ?? code)
  const interestText =
    labels.length === 0 ? '미선택' : labels.length <= 2 ? labels.join(' · ') : `${labels.slice(0, 2).join(' · ')} 외 ${labels.length - 2}`

  return (
    <section className="rounded-card border border-line-card bg-surface px-4 py-3.5">
      <div className="mb-3 flex items-center justify-between">
        <h2 className="text-base font-extrabold tracking-tight">관심지역 설정 요약</h2>
        <Link to="/watch?mode=edit" className="text-xs font-bold text-lime">
          수정
        </Link>
      </div>
      <div className="grid grid-cols-2 gap-2">
        <SummaryPill k="지역" v={`${regions.length}개`} sub={regions.slice(0, 2).join(' · ') || '지역 없음'} />
        <SummaryPill k="관심유형" v={interestText} sub={`${prefs.interestTypes.length}개 선택`} />
        <SummaryPill k="알림강도" v={alertLabel} sub={prefs.txAlertOptin ? '실거래 즉시 알림 켬' : '실거래 즉시 알림 꺼짐'} />
        <SummaryPill k="우선순위" v={regions[0] ?? '—'} sub="선택 순서 기준" />
      </div>
    </section>
  )
}

function SummaryPill({ k, v, sub }: { k: string; v: string; sub: string }) {
  return (
    <div className="min-w-0 rounded-inner bg-bg/55 px-3 py-2.5">
      <p className="text-[10px] font-bold text-faint">{k}</p>
      <p className="mt-1 truncate text-[13px] font-extrabold">{v}</p>
      <p className="mt-0.5 truncate text-[10px] text-faint">{sub}</p>
    </div>
  )
}

function formatEok(manwon: number | null): string {
  if (manwon == null) return '—'
  if (manwon < 10000) return `${manwon.toLocaleString()}만`
  const eok = Math.floor(manwon / 10000)
  const rest = manwon % 10000
  return rest === 0 ? `${eok}억` : `${eok}억 ${rest.toLocaleString()}만`
}

function StatLink({ to, v, k, cls }: { to: string; v: number; k: string; cls: string }) {
  return (
    <Link to={to} className="rounded-inner bg-bg/55 px-2 py-3 text-center transition active:bg-surface-2">
      <p className={cx('font-mono text-lg font-bold leading-none', cls)}>{v}</p>
      <p className="mt-1.5 text-[10px] font-bold text-faint">{k} ›</p>
    </Link>
  )
}
