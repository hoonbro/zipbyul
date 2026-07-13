import { Newspaper } from 'lucide-react'
import { IconBox, TagBadge } from '../components/ui'

const SOON_ITEMS = [
  '관심지역·관심유형 기준으로 부동산 뉴스 모아보기',
  '기사 3줄 AI 요약과 쉬운 말 설명',
  '뉴스 중요도 별점·카테고리 필터',
  '지표·일정과 연결된 관련 뉴스',
]

/** 뉴스 플레이스홀더 — 실제 구현은 Phase E(백엔드 P2 뉴스 파이프라인 선행). */
export default function News() {
  return (
    <div className="mx-auto flex w-full max-w-2xl flex-col gap-4">
      <div className="flex items-center gap-2">
        <h1 className="text-[22px] font-extrabold tracking-tight">뉴스</h1>
        <TagBadge color="var(--color-chart-2)">개발 예정</TagBadge>
      </div>

      <div className="rounded-card border border-line-card bg-surface px-5 py-8 text-center">
        <div className="mx-auto mb-4 w-fit">
          <IconBox size={64}>
            <Newspaper />
          </IconBox>
        </div>
        <p className="mb-2 text-lg font-extrabold tracking-tight">뉴스 · AI 요약은 2차 기능이에요</p>
        <p className="mx-auto max-w-[280px] text-[13px] leading-relaxed text-ink-2">
          1차 MVP는 공식 OpenAPI 기반 일정·공고·실거래·집값 전망 심리에 집중해요. 뉴스 수집과 AI
          요약은 출처·저작권·요약 품질을 검증한 뒤 추가할 예정이에요.
        </p>
      </div>

      <p className="text-[13px] font-bold text-muted">2차에서 제공될 내용</p>
      <ul className="flex flex-col gap-2">
        {SOON_ITEMS.map((t) => (
          <li
            key={t}
            className="flex items-center gap-3 rounded-card border border-dashed border-line-float bg-surface-2 px-4 py-3.5"
          >
            <span className="h-2 w-2 shrink-0 rounded-full bg-chart-2" />
            <span className="text-[13px] leading-snug text-ink-2">{t}</span>
          </li>
        ))}
      </ul>

      <p className="rounded-card bg-white/[0.03] px-4 py-3.5 text-xs leading-relaxed text-faint">
        ⓘ 뉴스 요약은 참고용으로만 제공되며, 일정·금액·자격 등 수치는 공식 원문을 기준으로 표시할
        예정이에요.
      </p>
    </div>
  )
}
