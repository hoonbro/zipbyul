import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { useOnline, useSourceStatus } from '../lib/hooks'
import { DelayBanner, OfflineBanner } from './ui'
import type { SourceStatusItem } from '../lib/types'

const HALT_HOURS = 12
const DELAY_HOURS = 6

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

function latestSuccess(items: SourceStatusItem[]): string | null {
  return items.reduce<string | null>((acc, s) => (s.lastSuccessAt && (!acc || s.lastSuccessAt > acc) ? s.lastSuccessAt : acc), null)
}

/** X2 수집 지연/중단 + X3 오프라인 배너 — 전 화면 콘텐츠 상단(비차단). */
export default function StatusBanners() {
  const online = useOnline()
  const { data: sources } = useSourceStatus()
  const [hiddenCode, setHiddenCode] = useState<string | null>(null)
  const navigate = useNavigate()

  if (!online) {
    const last = sources ? latestSuccess(sources) : null
    return <OfflineBanner lastUpdatedText={last ? fmtTime(last) : undefined} className="mb-4" />
  }
  if (!sources) return null

  const halted = sources.find((s) => !s.displayAvailable || (hoursSince(s.lastSuccessAt) ?? 0) >= HALT_HOURS)
  if (halted) {
    return (
      <DelayBanner
        severity="danger"
        title={`${halted.name} 수집 중단${(hoursSince(halted.lastSuccessAt) ?? 0) >= HALT_HOURS ? ` · ${HALT_HOURS}시간 이상` : ''}`}
        description="새 감지·알림이 멈춰 있습니다 · 복구되면 밀린 데이터를 한 번에 반영해요"
        actionLabel="상태 보기"
        onAction={() => navigate('/')}
        className="mb-4"
      />
    )
  }

  const delayed = sources.find((s) => (hoursSince(s.lastSuccessAt) ?? 0) >= DELAY_HOURS)
  if (delayed && hiddenCode !== delayed.sourceCode) {
    const normals = sources.filter((s) => s !== delayed).map((s) => s.name)
    return (
      <DelayBanner
        title={`${delayed.name} 수집이 지연되고 있어요`}
        description={`정보가 최신이 아닐 수 있습니다 · 마지막 성공 ${fmtTime(delayed.lastSuccessAt)}${normals.length > 0 ? ` · ${normals.join('·')}는 정상` : ''}`}
        actionLabel="숨기기"
        onAction={() => setHiddenCode(delayed.sourceCode)}
        className="mb-4"
      />
    )
  }
  return null
}
