import { useState } from 'react'
import { X } from 'lucide-react'
import { useOnline, useSourceStatus } from '../lib/hooks'
import { DelayBanner, SheetShell } from './ui'
import {
  sourceFreshnessThreshold,
  sourceImpactText,
  summarizeNormalSources,
} from './statusBannerText'
import type { SourceStatusItem } from '../lib/types'

function hoursSince(iso: string | null): number | null {
  if (!iso) return null
  return (Date.now() - new Date(iso).getTime()) / 3600000
}

function fmtTime(iso: string | null): string {
  if (!iso) return '기록 없음'
  const d = new Date(iso)
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  return d.toDateString() === new Date().toDateString() ? `오늘 ${hm}` : `${d.getMonth() + 1}/${d.getDate()} ${hm}`
}

/** X2 수집 지연/중단 배너. 오프라인에서는 홈의 연결 안내만 표시한다. */
export default function StatusBanners() {
  const online = useOnline()
  const { data: sources } = useSourceStatus()
  const [hiddenCode, setHiddenCode] = useState<string | null>(null)
  const [detailSource, setDetailSource] = useState<SourceStatusItem | null>(null)

  if (!online) return null
  if (!sources) return null

  const halted = sources.find((s) => {
    const { haltHours } = sourceFreshnessThreshold(s.sourceCode)
    return !s.displayAvailable || (hoursSince(s.lastSuccessAt) ?? 0) >= haltHours
  })
  if (halted) {
    const { haltHours } = sourceFreshnessThreshold(halted.sourceCode)
    const impact = sourceImpactText(halted.sourceCode)
    return (
      <>
        <DelayBanner
          severity="danger"
          title={`${halted.name} 수집 중단${(hoursSince(halted.lastSuccessAt) ?? 0) >= haltHours ? ` · ${haltHours}시간 이상` : ''}`}
          description={`${impact}이 멈춰 있습니다 · 복구되면 밀린 데이터를 반영해요`}
          actionLabel="상태 보기"
          onAction={() => setDetailSource(halted)}
          className="mb-4"
        />
        {detailSource && <SourceStatusSheet source={detailSource} onClose={() => setDetailSource(null)} />}
      </>
    )
  }

  const delayed = sources.find((s) => {
    const { delayHours } = sourceFreshnessThreshold(s.sourceCode)
    return (hoursSince(s.lastSuccessAt) ?? 0) >= delayHours
  })
  if (delayed && hiddenCode !== delayed.sourceCode) {
    const normals = sources.filter((s) => s !== delayed).map((s) => s.name)
    const normalSummary = summarizeNormalSources(normals)
    return (
      <DelayBanner
        title={`${delayed.name} 수집이 지연되고 있어요`}
        description={`정보가 최신이 아닐 수 있습니다 · 마지막 성공 ${fmtTime(delayed.lastSuccessAt)}${normalSummary ? ` · ${normalSummary}` : ''}`}
        actionLabel="숨기기"
        onAction={() => setHiddenCode(delayed.sourceCode)}
        className="mb-4"
      />
    )
  }
  return null
}

function SourceStatusSheet({ source, onClose }: { source: SourceStatusItem; onClose: () => void }) {
  const { haltHours } = sourceFreshnessThreshold(source.sourceCode)
  const status = source.displayAvailable ? `${haltHours}시간 이상 갱신 없음` : '화면 표시 중단'
  const impact = sourceImpactText(source.sourceCode)

  return (
    <SheetShell onClose={onClose}>
      <section role="dialog" aria-modal="true" aria-labelledby="source-status-title">
        <div className="flex items-start justify-between gap-3">
          <div>
            <p className="text-xs font-bold text-down">데이터 소스</p>
            <h2 id="source-status-title" className="mt-1 text-[18px] font-extrabold text-ink">
              소스 수집 상태
            </h2>
          </div>
          <button
            type="button"
            autoFocus
            aria-label="상태 상세 닫기"
            onClick={onClose}
            className="flex size-11 shrink-0 items-center justify-center rounded-full text-muted hover:bg-elevated hover:text-ink"
          >
            <X size={20} />
          </button>
        </div>

        <div className="mt-4 rounded-inner border border-down/25 bg-down/5 p-4">
          <div className="flex items-start justify-between gap-3">
            <p className="font-bold text-ink">{source.name}</p>
            <span className="shrink-0 rounded-full bg-down/12 px-2 py-1 text-[11px] font-extrabold text-down">
              수집 중단
            </span>
          </div>
          <p className="mt-2 text-sm leading-relaxed text-muted">
            마지막 성공 시각 이후 {impact}이 멈춘 상태입니다.
          </p>
        </div>

        <dl className="mt-4 divide-y divide-line">
          <StatusRow label="상태" value={status} danger />
          <StatusRow label="마지막 성공" value={fmtTime(source.lastSuccessAt)} />
          <StatusRow label="영향" value={impact} />
        </dl>

        <p className="mt-4 rounded-inner bg-elevated px-3.5 py-3 text-xs leading-relaxed text-muted">
          기존 정보는 마지막 성공 시각 기준으로 계속 볼 수 있으며, 복구되면 밀린 데이터를 반영합니다.
        </p>
      </section>
    </SheetShell>
  )
}

function StatusRow({ label, value, danger = false }: { label: string; value: string; danger?: boolean }) {
  return (
    <div className="flex items-start justify-between gap-4 py-3">
      <dt className="text-sm text-muted">{label}</dt>
      <dd className={`text-right text-sm font-bold ${danger ? 'text-down' : 'text-ink'}`}>{value}</dd>
    </div>
  )
}
