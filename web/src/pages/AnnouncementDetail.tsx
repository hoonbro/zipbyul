import { useState, type ReactNode } from 'react'
import { ChevronLeft, FileWarning } from 'lucide-react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { Button, DdayBadge, ErrorState, LoadingSwitch, Skeleton, TagBadge, cx } from '../components/ui'
import { PRESENTATION_TYPE_LABELS, SUPPLY_TYPE_LABELS } from '../lib/constants'
import { useAnnouncement } from '../lib/hooks'
import type { AnnouncementOffering, AnnouncementSite, PrivateMarginView } from '../lib/types'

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

/** 원 단위 금액 → 억/만 표기 (예: 45_000_000 → 4,500만 / 1_180_000_000 → 11억 8,000만). */
function formatWon(won: number): string {
  const manwon = Math.round(won / 10_000)
  if (manwon < 10_000) return `${manwon.toLocaleString()}만`
  const eok = Math.floor(manwon / 10_000)
  const rest = manwon % 10_000
  return rest === 0 ? `${eok}억` : `${eok}억 ${rest.toLocaleString()}만`
}

const PRIVATE_MARGIN_REASON: Record<string, string> = {
  INSUFFICIENT_COMPARABLES: '비교할 실거래가 적어 정식 판정 기준에는 미달합니다.',
  TARGET_ATTRIBUTES_INCOMPLETE: '대상 단지의 주소·좌표·준공 정보가 부족합니다.',
  TARGET_IDENTITY_UNVERIFIED: '공고와 실제 단지가 같은 곳인지 아직 확인되지 않았습니다.',
  MODEL_UNCALIBRATED: '과거 실거래를 통한 정확도 검증 전 참고값입니다.',
  COST_BASIS_MISMATCH: '의무 옵션을 포함한 전체 계약금액이 확인되지 않았습니다.',
  REFERENCE_ONLY: '입주 전 신축이라 확인된 인접 생활권의 준공 아파트를 비교한 참고값입니다.',
}

function formatManwon(value: number): string {
  const sign = value < 0 ? '-' : value > 0 ? '+' : ''
  return `${sign}${formatWon(Math.abs(value) * 10_000)}`
}

function PrivateMarginSection({ value }: { value: PrivateMarginView }) {
  const includesNewSupplyReference = value.units.some(
    (unit) => unit.valuationBasis === 'COMPLETED_HOME_REFERENCE',
  )
  return (
    <section className="rounded-card border border-warn/30 bg-warn/[0.04] p-4">
      <div className="flex flex-wrap items-center gap-2">
        <h2 className="text-base font-extrabold text-ink">안전마진</h2>
        <TagBadge color="var(--color-warn)">개인용 · 검증 전</TagBadge>
        <span className="ml-auto font-mono text-[10px] text-faint">계산 {value.calculationDate}</span>
      </div>
      <p className="mt-2 text-xs leading-relaxed text-muted">
        주변 유사 아파트 실거래와 공고 공급가를 단순 비교한 참고값입니다. 선택 옵션·취득세·중개보수·
        대출이자는 포함하지 않습니다.
      </p>
      {includesNewSupplyReference && (
        <p className="mt-1 text-[11px] leading-relaxed text-warn">
          입주 전 신축은 전매·거주의무와 수익공유형 모기지 등 공공분양 조건을 반영하지 않은 가격 비교입니다.
        </p>
      )}

      <div className="mt-4 flex flex-col gap-2.5">
        {value.units.map((unit) => {
          const available = unit.pointEstimateManwon != null
          const lowConfidence = unit.transactionCount < 10 || unit.distinctComplexCount < 3
          const isNewSupplyReference = unit.valuationBasis === 'COMPLETED_HOME_REFERENCE'
          return (
            <article key={unit.snapshotId} className="rounded-inner border border-line-card bg-surface px-3.5 py-3">
              <div className="flex flex-wrap items-start gap-x-3 gap-y-1">
                <div>
                  <p className="text-sm font-extrabold text-ink">
                    {unit.houseType?.trim() || (unit.areaM2 != null ? `전용 ${unit.areaM2}㎡` : '주택형 미상')}
                  </p>
                  {unit.areaM2 != null && unit.houseType && (
                    <p className="font-mono text-[10px] text-faint">전용 {unit.areaM2}㎡</p>
                  )}
                  {isNewSupplyReference && (
                    <p className="mt-1 text-[10px] font-bold text-warn">분양가 vs 인접 생활권 준공아파트</p>
                  )}
                </div>
                <div className="ml-auto text-right">
                  {unit.simplePriceDifferenceManwon != null ? (
                    <>
                      <p
                        className={cx(
                          'font-mono text-base font-extrabold',
                          unit.simplePriceDifferenceManwon > 0
                            ? 'text-lime'
                            : unit.simplePriceDifferenceManwon < 0
                              ? 'text-down'
                              : 'text-muted',
                        )}
                      >
                        {formatManwon(unit.simplePriceDifferenceManwon)}
                      </p>
                      <p className="text-[10px] text-faint">
                        공급가 대비 단순 가격차이
                        {unit.simplePriceDifferenceRatio != null
                          ? ` · ${(unit.simplePriceDifferenceRatio * 100).toFixed(1)}%`
                          : ''}
                      </p>
                    </>
                  ) : (
                    <p className="text-sm font-bold text-faint">산출 불가</p>
                  )}
                </div>
              </div>

              {available && (
                <dl className="mt-3 grid grid-cols-2 gap-2 border-t border-line pt-3 text-xs sm:grid-cols-3">
                  <div>
                    <dt className="text-faint">공급가</dt>
                    <dd className="mt-0.5 font-mono font-bold text-ink">
                      {unit.supplyAmountManwon != null ? formatManwon(unit.supplyAmountManwon).replace('+', '') : '확인 안 됨'}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-faint">
                      {isNewSupplyReference ? '준공아파트 참고시세' : '비교가격 중앙값'}
                    </dt>
                    <dd className="mt-0.5 font-mono font-bold text-ink">
                      {formatManwon(unit.pointEstimateManwon!).replace('+', '')}
                    </dd>
                  </div>
                  <div>
                    <dt className="text-faint">거래 분포</dt>
                    <dd className="mt-0.5 font-mono font-bold text-ink">
                      {unit.evidenceP25Manwon != null && unit.evidenceP75Manwon != null
                        ? `${formatManwon(unit.evidenceP25Manwon).replace('+', '')}–${formatManwon(unit.evidenceP75Manwon).replace('+', '')}`
                        : '확인 안 됨'}
                    </dd>
                  </div>
                </dl>
              )}

              <div className="mt-2.5 flex flex-wrap gap-x-3 gap-y-1 text-[10px] text-faint">
                <span>
                  표본 {unit.transactionCount}건 · {unit.distinctComplexCount}단지
                </span>
                <span className={lowConfidence ? 'font-bold text-warn' : ''}>
                  {lowConfidence ? '신뢰 낮음' : '검증 전'}
                </span>
                {unit.marketAsOfDate && <span>가격 기준일 {unit.marketAsOfDate}</span>}
              </div>
              {unit.unavailableReason && (
                <p className="mt-2 text-[11px] leading-relaxed text-muted">
                  {PRIVATE_MARGIN_REASON[unit.unavailableReason] ?? '정식 판정 전 참고 결과입니다.'}
                </p>
              )}
            </article>
          )
        })}
      </div>
    </section>
  )
}

/** 최소~최대 금액 요약 (같으면 단일 값). */
function wonRange(min: number | null, max: number | null): string | null {
  if (min == null && max == null) return null
  if (min != null && max != null && min !== max) return `${formatWon(min)}~${formatWon(max)}`
  return formatWon((min ?? max)!)
}

/** 공고 일정을 기기 캘린더용 ICS(전일 이벤트)로 만들어 다운로드. 백엔드 없이 클라이언트에서 생성. */
function downloadSchedule(title: string, id: number, items: { label: string; date: string | null }[]) {
  const dated = items.filter((i) => i.date)
  if (dated.length === 0) return
  const stamp = new Date().toISOString().replace(/[-:]/g, '').split('.')[0] + 'Z'
  const events = dated.map((it) => {
    const ymd = it.date!.replace(/-/g, '')
    return [
      'BEGIN:VEVENT',
      `UID:zipbyul-${id}-${it.label}@zipbyul`,
      `DTSTAMP:${stamp}`,
      `DTSTART;VALUE=DATE:${ymd}`,
      `SUMMARY:[집별] ${title} · ${it.label}`,
      'END:VEVENT',
    ].join('\r\n')
  })
  const ics = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//zipbyul//KO', ...events, 'END:VCALENDAR'].join('\r\n')
  const url = URL.createObjectURL(new Blob([ics], { type: 'text/calendar;charset=utf-8' }))
  const a = document.createElement('a')
  a.href = url
  a.download = `zipbyul-${id}.ics`
  a.click()
  URL.revokeObjectURL(url)
}

/** W3 「주택형 59·84」 — 오퍼링 주택형의 전용면적 숫자 부분을 중복 없이 요약. */
function houseTypeSummary(sites: AnnouncementSite[]): string | null {
  const names = sites.flatMap((s) => s.offerings.map((o) => o.houseType)).filter((t): t is string => !!t)
  const keys = [...new Set(names.map((n) => /^\d+/.exec(n)?.[0] ?? n))]
  if (keys.length === 0) return null
  return keys.length > 4 ? `${keys.slice(0, 4).join('·')} 외 ${keys.length - 4}` : keys.join('·')
}

const SITE_KIND_LABELS: Record<AnnouncementSite['siteKind'], string> = {
  COMPLEX: '단지',
  PROPERTY: '개별 물건',
}

/** 사이트별 주택형·공급조건 표 — 보증금/월임대료 컬럼은 값이 있을 때만 노출(B2 표 구조). */
function OfferingTable({ offerings }: { offerings: AnnouncementOffering[] }) {
  const hasArea = offerings.some((o) => o.areaM2 != null)
  const hasCount = offerings.some((o) => (o.supplyCount ?? o.totalCount) != null)
  const hasDeposit = offerings.some((o) => o.depositMinWon != null || o.depositMaxWon != null)
  const hasRent = offerings.some((o) => o.monthlyRentMinWon != null || o.monthlyRentMaxWon != null)
  const columns = [
    'minmax(48px,auto)',
    ...(hasArea ? ['1fr'] : []),
    ...(hasCount ? ['1fr'] : []),
    ...(hasDeposit ? ['1.4fr'] : []),
    ...(hasRent ? ['1fr'] : []),
  ].join(' ')
  return (
    <div className="mt-3">
      <div
        className="grid gap-2 pb-1.5 text-[11px] font-bold text-muted"
        style={{ gridTemplateColumns: columns }}
      >
        <span>주택형</span>
        {hasArea && <span className="text-right">전용</span>}
        {hasCount && <span className="text-right">세대</span>}
        {hasDeposit && <span className="text-right">보증금</span>}
        {hasRent && <span className="text-right">월임대료</span>}
      </div>
      {offerings.map((o) => (
        <div
          key={o.id}
          className="grid items-center gap-2 border-t border-line py-2 font-mono text-xs font-medium text-ink"
          style={{ gridTemplateColumns: columns }}
        >
          <span className="truncate font-sans font-bold">{o.houseType ?? '—'}</span>
          {hasArea && (
            <span className="text-right text-muted">{o.areaM2 != null ? `${o.areaM2}㎡` : '—'}</span>
          )}
          {hasCount && (
            <span className="text-right">
              {(o.supplyCount ?? o.totalCount) != null ? (o.supplyCount ?? o.totalCount)!.toLocaleString() : '—'}
            </span>
          )}
          {hasDeposit && <span className="text-right">{wonRange(o.depositMinWon, o.depositMaxWon) ?? '—'}</span>}
          {hasRent && (
            <span className="text-right">{wonRange(o.monthlyRentMinWon, o.monthlyRentMaxWon) ?? '—'}</span>
          )}
        </div>
      ))}
    </div>
  )
}

const VISIBLE_SITES = 6

/** 공급 위치·주택형 — 다단지(COMPLEX 복수)·산재형(PROPERTY 목록) 공통 렌더. */
function SiteSection({ sites }: { sites: AnnouncementSite[] }) {
  const [expanded, setExpanded] = useState(false)
  const complexCount = sites.filter((s) => s.siteKind === 'COMPLEX').length
  const propertyCount = sites.length - complexCount
  const visible = expanded ? sites : sites.slice(0, VISIBLE_SITES)
  return (
    <section>
      <div className="mb-3 flex items-baseline justify-between">
        <h2 className="text-base font-extrabold">공급 위치·주택형</h2>
        {sites.length > 1 && (
          <span className="font-mono text-[11px] font-semibold text-faint">
            {[
              complexCount > 0 ? `단지 ${complexCount}` : null,
              propertyCount > 0 ? `개별 물건 ${propertyCount}` : null,
            ]
              .filter(Boolean)
              .join(' · ')}
          </span>
        )}
      </div>
      <ul className="flex flex-col gap-2.5">
        {visible.map((site) => {
          const complexLink =
            site.siteKind === 'COMPLEX' && site.complexNorm && site.regionName
              ? `/complex?gu=${encodeURIComponent(site.regionName)}&norm=${encodeURIComponent(site.complexNorm)}&name=${encodeURIComponent(site.name ?? '')}`
              : null
          return (
            <li key={site.id} className="rounded-card border border-line-card bg-surface px-4 py-3.5">
              <div className="flex items-center gap-2">
                <TagBadge color={site.siteKind === 'COMPLEX' ? 'var(--color-lime)' : 'var(--color-muted)'}>
                  {SITE_KIND_LABELS[site.siteKind]}
                </TagBadge>
                {complexLink ? (
                  <Link to={complexLink} className="flex min-w-0 items-center gap-1 text-sm font-extrabold text-ink hover:text-lime">
                    <span className="truncate">{site.name ?? site.address ?? '위치 미상'}</span>
                    <span className="shrink-0 text-faint">›</span>
                  </Link>
                ) : (
                  <span className="min-w-0 truncate text-sm font-extrabold text-ink">
                    {site.name ?? site.address ?? '위치 미상'}
                  </span>
                )}
              </div>
              {(site.address || site.regionName) && (
                <p className="mt-1 truncate text-[11px] text-faint">
                  {site.address ?? [site.regionName, site.dongName].filter(Boolean).join(' ')}
                </p>
              )}
              {site.offerings.length > 0 && <OfferingTable offerings={site.offerings} />}
            </li>
          )
        })}
      </ul>
      {!expanded && sites.length > VISIBLE_SITES && (
        <button
          type="button"
          onClick={() => setExpanded(true)}
          className="mt-2.5 w-full rounded-inner border border-dashed border-line-input py-2.5 text-xs font-bold text-faint transition hover:bg-surface-2"
        >
          전체 {sites.length}곳 모두 보기
        </button>
      )}
    </section>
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

/** W3 웹 가로 스텝 타임라인 — 공고→접수시작→마감→발표→계약. 완료 lime·임박 warn·예정 track. */
function HorizontalTimeline({ items }: { items: { label: string; date: string | null }[] }) {
  const visible = items.filter((i) => i.date)
  if (visible.length === 0) return null
  const activeIdx = visible.findIndex((i) => (ddayOf(i.date) ?? -1) >= 0)
  return (
    <ol className="flex items-start">
      {visible.map((it, i) => {
        const d = ddayOf(it.date)!
        const done = d < 0
        const active = i === activeIdx
        const reached = done || active
        return (
          <li key={it.label} className="flex flex-1 flex-col gap-2">
            <div className="flex items-center">
              {i > 0 && (
                <span className={cx('h-0.5 flex-1', reached ? 'bg-lime' : 'bg-track')} />
              )}
              <span
                className={cx(
                  'h-3 w-3 shrink-0 rounded-full',
                  done ? 'bg-lime' : active ? 'bg-warn ring-4 ring-warn/20' : 'bg-track',
                )}
              />
              {i < visible.length - 1 && (
                <span className={cx('h-0.5 flex-1', done ? 'bg-lime' : 'bg-track')} />
              )}
            </div>
            <div>
              <p className={cx('text-[11px]', active ? 'font-bold text-warn' : 'text-muted')}>{it.label}</p>
              <p className={cx('font-mono text-[13px] font-bold', active ? 'text-warn' : done ? 'text-ink-2' : 'text-muted')}>
                {md(it.date)}
              </p>
            </div>
          </li>
        )
      })}
    </ol>
  )
}

export default function AnnouncementDetail() {
  const { id } = useParams()
  const { data, isLoading, isError } = useAnnouncement(Number(id))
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
  // 가로 타임라인은 공고일(published)까지 앞에 붙여 5스텝으로 (세로 요약은 접수~계약만).
  const fullSchedule = [{ label: '공고', date: data.publishedDate }, ...schedule]
  const next = nextSchedule(schedule)
  const sites = data.sites ?? []
  const houseTypes = houseTypeSummary(sites)
  const rental = data.presentationType === 'COMPLEX_RENTAL' || data.presentationType === 'SCATTERED_RENTAL'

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
          {rental && (
            <TagBadge color="var(--color-muted)">{PRESENTATION_TYPE_LABELS[data.presentationType]}</TagBadge>
          )}
          {data.regionName && (
            <span className="text-xs text-muted">
              {data.regions?.length > 1 ? `${data.regionName} 외 ${data.regions.length - 1}곳` : data.regionName}
            </span>
          )}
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
        <SummaryPill label="공급 특징">
          <div className="flex flex-wrap gap-1.5">
            {data.priceCap && <TagBadge color="var(--color-muted)">분양가상한제</TagBadge>}
            {data.supplyType === 'UNRANKED' && <TagBadge color="var(--color-muted)">무순위</TagBadge>}
            {!data.priceCap && data.supplyType !== 'UNRANKED' && (
              <span className="text-sm font-bold text-faint">—</span>
            )}
          </div>
        </SummaryPill>
        <SummaryPill label="출처">
          <span className="line-clamp-1 text-sm font-bold text-ink">{data.sourceName}</span>
        </SummaryPill>
      </section>

      {/* W3 핵심 정보 카드 — 공급 세대·주택형·임대 조건 (있는 것만) */}
      {(data.totalSupplyCount != null || houseTypes || (rental && data.minDepositWon != null)) && (
        <section className="grid gap-2.5 sm:grid-cols-3">
          {data.totalSupplyCount != null && (
            <SummaryPill label="공급 세대">
              <span className="font-mono text-base font-bold text-ink">
                {data.totalSupplyCount.toLocaleString()}세대
              </span>
            </SummaryPill>
          )}
          {houseTypes && (
            <SummaryPill label="주택형">
              <span className="font-mono text-base font-bold text-ink">{houseTypes}</span>
            </SummaryPill>
          )}
          {rental && data.minDepositWon != null && (
            <SummaryPill label="임대 조건 (최소)">
              <span className="font-mono text-base font-bold text-ink">
                {formatWon(data.minDepositWon)}
                {data.minMonthlyRentWon != null && (
                  <span className="text-muted"> / 월 {formatWon(data.minMonthlyRentWon)}</span>
                )}
              </span>
            </SummaryPill>
          )}
        </section>
      )}

      {data.privateMargin && <PrivateMarginSection value={data.privateMargin} />}

      {/* 일정 — 웹은 가로 스텝, 앱은 세로 타임라인 */}
      <section className="rounded-card border border-line-card bg-surface p-4">
        <h2 className="mb-4 text-base font-extrabold">일정</h2>
        <div className="hidden lg:block">
          <HorizontalTimeline items={fullSchedule} />
        </div>
        <div className="lg:hidden">
          <ScheduleTimeline items={schedule} />
        </div>
        {data.pblancNo && (
          <p className="mt-3 border-t border-line pt-3 font-mono text-[11px] text-faint">공고번호 {data.pblancNo}</p>
        )}
      </section>

      {sites.length > 0 && <SiteSection sites={sites} />}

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

      <div className="flex flex-wrap gap-2">
        <Button size="cta" className="min-w-[140px] flex-1" onClick={() => navigate('/settings')}>
          마감 알림 켜기
        </Button>
        {fullSchedule.some((i) => i.date) && (
          <button
            type="button"
            onClick={() => downloadSchedule(data.title ?? '공고', data.id, fullSchedule)}
            className="flex h-[52px] min-w-[140px] flex-1 items-center justify-center gap-1.5 rounded-[14px] border border-line-input bg-surface-2 text-[15px] font-extrabold text-ink transition hover:bg-surface-3"
          >
            캘린더에 추가
          </button>
        )}
        {data.sourceUrl && (
          <a
            href={data.sourceUrl}
            target="_blank"
            rel="noreferrer"
            className="flex h-[52px] min-w-[140px] flex-1 items-center justify-center gap-1.5 rounded-[14px] border border-line-input bg-surface-2 text-[15px] font-extrabold text-ink transition hover:bg-surface-3"
          >
            원문 보기 ↗
          </a>
        )}
      </div>
    </div>
  )
}
