import type { ReactNode } from 'react'
import { ChevronLeft, FileWarning } from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { MarginBadge } from '../components/MarginBadge'
import { Button, DdayBadge, ErrorState, LoadingSwitch, PartialFailureToast, Skeleton, TagBadge, cx } from '../components/ui'
import { SUPPLY_TYPE_LABELS } from '../lib/constants'
import { useAnnouncement } from '../lib/hooks'
import type { AnnouncementMargin } from '../lib/types'

// 비교 기준 단위 (백엔드 basisLevel). 동·구 단계는 준신축만 비교(신축 보정).
const BASIS_LABEL: Record<string, string> = {
  COMPLEX: '같은 단지 실거래',
  PRESALE: '인근 분양권 실거래',
  PRESALE_GU: '자치구·분양권 실거래',
  DONG: '같은 동·준신축 실거래',
  GU: '자치구·준신축 실거래',
}

const SALE_SUPPLY_TYPES = new Set(['PRIVATE_SALE', 'UNRANKED', 'PUBLIC_SALE', 'OFFICETEL'])
const RENTAL_SUPPLY_TYPES = new Set([
  'HAPPY_HOUSE',
  'NATIONAL_RENTAL',
  'PURCHASE_RENTAL',
  'JEONSE_RENTAL',
  'YOUTH_SAFE_HOUSE',
  'LONG_TERM_JEONSE',
])

const eok = (manwon: number | null): string => {
  if (manwon == null) return '—'
  const v = manwon / 10000
  return `${Number.isInteger(v) ? v : v.toFixed(1)}억`
}
const marginText = (manwon: number | null): string => {
  if (manwon == null) return '—'
  return `${manwon >= 0 ? '+' : '-'}${eok(Math.abs(manwon))}`
}
const ratioText = (ratio: number | null): string => {
  if (ratio == null) return ''
  return ` ${ratio >= 0 ? '+' : ''}${(ratio * 100).toFixed(0)}%`
}

function ddayOf(iso: string | null): number | null {
  if (!iso) return null
  const [y, m, d] = iso.split('-').map(Number)
  const today = new Date()
  const t0 = new Date(today.getFullYear(), today.getMonth(), today.getDate())
  return Math.round((new Date(y, m - 1, d).getTime() - t0.getTime()) / 86400000)
}

const md = (iso: string | null): string => {
  if (!iso) return '미정'
  const m = /^\d{4}-(\d{2})-(\d{2})/.exec(iso)
  return m ? `${Number(m[1])}/${Number(m[2])}` : iso
}

function marginFallback(supplyType: string | null): string | undefined {
  return supplyType && RENTAL_SUPPLY_TYPES.has(supplyType) ? '임대형' : undefined
}

function nextSchedule(items: { label: string; date: string | null }[]) {
  return items
    .map((it) => ({ ...it, d: ddayOf(it.date) }))
    .filter((it): it is { label: string; date: string; d: number } => it.date != null && it.d != null && it.d >= 0)
    .sort((a, b) => a.d - b.d)[0]
}

function SummaryPill({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="rounded-card border border-line-card bg-surface px-4 py-3">
      <p className="text-[11px] font-bold text-muted">{label}</p>
      <div className="mt-2 min-h-6">{children}</div>
    </div>
  )
}

function DeadlineStatus({ d }: { d: number }) {
  if (d > 365) return <TagBadge color="var(--color-live)">접수중</TagBadge>
  return <DdayBadge d={d} />
}

/** 일정 타임라인 — 완료 lime · 임박(다음 마감) warn+링 · 예정 track. */
function ScheduleTimeline({
  items,
}: {
  items: { label: string; date: string | null }[]
}) {
  const visible = items.filter((i) => i.date)
  if (visible.length === 0) return null
  // 오늘 이후 첫 일정이 '활성'
  const activeIdx = visible.findIndex((i) => (ddayOf(i.date) ?? -1) >= 0)
  return (
    <ol className="flex flex-col gap-0">
      {visible.map((it, i) => {
        const d = ddayOf(it.date)!
        const done = d < 0
        const active = i === activeIdx
        return (
          <li key={it.label} className="flex gap-3">
            <div className="flex flex-col items-center">
              <span
                className={cx(
                  'mt-1 h-2.5 w-2.5 shrink-0 rounded-full',
                  done ? 'bg-lime' : active ? 'bg-warn ring-[3px] ring-warn/20' : 'bg-track',
                )}
              />
              {i < visible.length - 1 && <span className="w-0.5 flex-1 bg-line-card" />}
            </div>
            <div className="flex flex-1 items-baseline justify-between pb-4">
              <span className={cx('text-sm', active ? 'font-extrabold text-ink' : done ? 'font-bold text-ink-2' : 'font-bold text-muted')}>
                {it.label}
              </span>
              <span className={cx('font-mono text-xs font-semibold', active ? 'text-warn' : done ? 'text-faint' : 'text-muted')}>
                {md(it.date)}
                {done ? ' 완료' : active ? (d === 0 ? ' 오늘' : d > 365 ? ' 접수중' : ` D-${d}`) : ''}
              </span>
            </div>
          </li>
        )
      })}
    </ol>
  )
}

function MarginSection({ margin }: { margin: AnnouncementMargin }) {
  const sample = Math.max(0, ...margin.units.map((u) => u.sampleCount))
  return (
    <section className="rounded-card border border-up/25 bg-surface p-4">
      <div className="mb-3 flex flex-wrap items-center gap-2">
        <h2 className="text-base font-extrabold">안전마진</h2>
        <MarginBadge grade={margin.representativeGrade} />
        {margin.priceCap && <TagBadge color="var(--color-muted)">분상제</TagBadge>}
        {margin.unranked && <TagBadge color="var(--color-muted)">무순위</TagBadge>}
      </div>

      {/* 주택형 | 분양가 | 시세 중위 | 마진 */}
      <div className="grid grid-cols-[56px_1fr_1fr_1fr] gap-2 font-mono text-[13px] font-medium">
        <span className="text-[11px] font-bold text-muted">주택형</span>
        <span className="text-right text-[11px] font-bold text-muted">분양가</span>
        <span className="text-right text-[11px] font-bold text-muted">시세 중위</span>
        <span className="text-right text-[11px] font-bold text-muted">마진</span>
        {margin.units.map((u, i) => {
          const unavailable = u.grade === 'UNAVAILABLE'
          const marginColor = { HIGH: 'text-up', MID: 'text-warn', LOW: 'text-down' }[u.grade] ?? 'text-ink-2'
          return (
            <div key={`${u.houseType}-${i}`} className="col-span-4 grid grid-cols-subgrid border-t border-line py-1.5">
              <span className="font-sans font-bold text-ink">{u.houseType ?? '—'}</span>
              <span className="text-right text-ink-2">{eok(u.supplyAmountManwon)}</span>
              <span className="text-right text-ink-2">{unavailable ? '표본 부족' : eok(u.marketMedianManwon)}</span>
              <span className={cx('text-right font-bold', unavailable ? 'text-faint' : marginColor)}>
                {unavailable ? '—' : marginText(u.marginManwon) + ratioText(u.marginRatio)}
              </span>
            </div>
          )
        })}
      </div>

      <p className="mt-3 text-[11px] leading-[1.55] text-muted">
        비교 기준 <span className="font-bold text-ink-2">{margin.basisLevel ? BASIS_LABEL[margin.basisLevel] : '인근 실거래'}</span>
        {` · ${margin.basisMonths}개월 · ±5㎡${sample > 0 ? ` · 표본 ${sample}건` : ''} (${margin.basisRegion})`}
        <br />
        참고용 지표이며 투자 판단의 근거가 아닙니다.
      </p>
    </section>
  )
}

/** X4 — 마진만 실패(공고·일정 정상) 부분 실패 카드. */
function MarginUnavailableCard({ onRetry }: { onRetry: () => void }) {
  return (
    <div className="rounded-card border border-dashed border-line-float p-4 text-center">
      <p className="text-[13px] font-extrabold text-muted">안전마진을 불러오지 못했어요</p>
      <p className="mt-1 text-[11px] leading-[1.55] text-faint">
        공고 정보와 일정은 정상입니다. 마진 분석만 잠시 후 다시 시도해 주세요.
      </p>
      <Button variant="secondary" onClick={onRetry} className="mt-3 h-8 px-4 text-xs">
        다시 시도
      </Button>
    </div>
  )
}

export default function AnnouncementDetail() {
  const { id } = useParams()
  const { data, isLoading, isError, refetch } = useAnnouncement(Number(id))
  const navigate = useNavigate()

  if (isLoading) {
    return (
      <LoadingSwitch
        skeleton={
          <div className="flex flex-col gap-4">
            <Skeleton className="h-8 w-2/3" />
            <Skeleton className="h-40 rounded-card" />
            <Skeleton className="h-56 rounded-card" />
          </div>
        }
      />
    )
  }
  if (isError || !data) {
    return (
      <ErrorState
        icon={<FileWarning />}
        title="공고를 찾을 수 없어요"
        onRetry={() => navigate('/announcements')}
      />
    )
  }

  const schedule = [
    { label: '접수 시작', date: data.applyStart },
    { label: '접수 마감', date: data.applyEnd },
    { label: '당첨자 발표', date: data.winnerAnnounceDate },
    { label: '계약', date: data.contractDate },
  ]
  const next = nextSchedule(schedule)

  const marginMissing = !data.margin && SALE_SUPPLY_TYPES.has(data.supplyType ?? '')

  return (
    <div className="flex flex-col gap-5">
      <Link to="/announcements" className="inline-flex items-center gap-1 text-sm font-bold text-muted">
        <ChevronLeft size={16} strokeWidth={1.8} /> 목록
      </Link>

      <div>
        <div className="mb-2.5 flex items-center gap-2">
          <TagBadge color="var(--color-live)">
            {SUPPLY_TYPE_LABELS[data.supplyType ?? ''] ?? data.supplyType ?? '기타'}
          </TagBadge>
          {data.regionName && <span className="text-xs text-muted">{data.regionName}</span>}
        </div>
        <h1 className="text-[22px] font-extrabold leading-snug tracking-tight">{data.title ?? '(제목 없음)'}</h1>
        <p className="mt-1.5 text-[13px] text-muted">{data.sourceName}</p>
      </div>

      <section className="grid gap-2.5 sm:grid-cols-3">
        <SummaryPill label="다음 일정">
          {next ? (
            <div className="flex items-center justify-between gap-2">
              <span className="text-sm font-extrabold text-ink">{next.label}</span>
              <DeadlineStatus d={next.d} />
            </div>
          ) : (
            <span className="text-sm font-bold text-faint">일정 종료</span>
          )}
        </SummaryPill>
        <SummaryPill label="안전마진">
          <MarginBadge
            grade={data.margin?.representativeGrade}
            fallbackLabel={marginFallback(data.supplyType)}
          />
        </SummaryPill>
        <SummaryPill label="출처">
          <span className="line-clamp-1 text-sm font-bold text-ink">{data.sourceName}</span>
        </SummaryPill>
      </section>

      <div className="flex flex-col gap-5 lg:grid lg:grid-cols-[1fr_360px] lg:items-start">
        <div className="flex min-w-0 flex-col gap-5">
          {data.margin && data.margin.units.length > 0 && <MarginSection margin={data.margin} />}
          {marginMissing && <MarginUnavailableCard onRetry={() => refetch()} />}

          {data.summary && Object.keys(data.summary).length > 0 && (
            <dl className="rounded-card border border-line-card bg-surface px-4">
              {Object.entries(data.summary).map(([k, v], i, arr) => (
                <div
                  key={k}
                  className={cx(
                    'flex items-center justify-between gap-4 py-3',
                    i < arr.length - 1 && 'border-b border-line',
                  )}
                >
                  <dt className="shrink-0 text-[13px] text-muted">{k}</dt>
                  <dd className="text-right text-sm font-bold text-ink">{String(v)}</dd>
                </div>
              ))}
            </dl>
          )}
        </div>

        {/* 일정 타임라인 */}
        <section className="rounded-card border border-line-card bg-surface p-4">
          <h2 className="mb-3 text-base font-extrabold">일정</h2>
          <ScheduleTimeline items={schedule} />
          {data.pblancNo && (
            <p className="border-t border-line pt-3 font-mono text-[11px] text-faint">공고번호 {data.pblancNo}</p>
          )}
        </section>
      </div>

      {marginMissing && <PartialFailureToast onRetry={() => refetch()} />}

      <div className="flex gap-2">
        <Button size="cta" className="flex-1" onClick={() => navigate('/settings')}>
          마감 알림 켜기
        </Button>
        {data.sourceUrl && (
          <a
            href={data.sourceUrl}
            target="_blank"
            rel="noreferrer"
            className="flex h-[52px] flex-1 items-center justify-center gap-1.5 rounded-[14px] border border-line-input bg-surface-2 text-[15px] font-extrabold text-ink transition hover:bg-surface-3"
          >
            원문 보기 ↗
          </a>
        )}
      </div>
    </div>
  )
}
