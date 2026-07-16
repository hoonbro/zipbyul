import { useState } from 'react'
import { RegionPicker } from './RegionPicker'
import { Button, cx, FilterChip } from './ui'
import { DEFAULT_ALERT_LEVEL, INTEREST_TYPES } from '../lib/constants'
import { useSavePreferences } from '../lib/hooks'

interface WebFirstVisitOnboardingProps {
  onDismiss: () => void
}

/** O1 — 웹 첫 방문 온보딩 모달. 저장 전에는 홈을 둘러볼 수 있게 오버레이만 닫을 수 있다. */
export default function WebFirstVisitOnboarding({ onDismiss }: WebFirstVisitOnboardingProps) {
  const save = useSavePreferences()
  const [regions, setRegions] = useState<string[]>([])
  const [interests, setInterests] = useState<string[]>([])

  const toggleInterest = (code: string) =>
    setInterests((s) => (s.includes(code) ? s.filter((v) => v !== code) : [...s, code]))

  const canStart = regions.length > 0 && interests.length > 0
  const start = () =>
    save.mutate(
      {
        alertLevel: DEFAULT_ALERT_LEVEL,
        interestTypes: interests,
        watchRegions: regions.map((guName) => ({ guName })),
        dndStart: '22:00',
        dndEnd: '08:00',
      },
      { onSuccess: onDismiss },
    )

  return (
    <div className="fixed inset-0 z-50 hidden items-center justify-center bg-black/60 px-8 py-10 lg:flex">
      <section className="flex max-h-[88vh] w-full max-w-[720px] flex-col overflow-hidden rounded-card border border-line-float bg-surface shadow-[0_32px_90px_rgba(0,0,0,0.6)]">
        <header className="flex items-center justify-between gap-4 px-6 pt-6">
          <span className="flex items-center gap-2.5">
            <span className="flex h-[30px] w-[30px] items-center justify-center rounded-[9px] bg-lime text-sm font-extrabold text-on-lime">
              집
            </span>
            <span className="text-[15px] font-extrabold">집별</span>
          </span>
          <button type="button" onClick={onDismiss} className="text-xs font-bold text-faint transition hover:text-muted">
            둘러보기 먼저 →
          </button>
        </header>

        <div className="min-h-0 flex-1 overflow-y-auto px-6 py-5 [scrollbar-width:none]">
          <h1 className="text-[23px] font-extrabold leading-snug tracking-tight">
            가입 없이, 우리 동네
            <br />
            집 기회만 골라 봅니다
          </h1>
          <p className="mt-2 max-w-[560px] text-[13px] leading-relaxed text-muted">
            서울 · 경기에서 자치구를 고르면 그 자치구 전체의 공고 · 접수 마감 · 실거래를 보여드려요.
            이 브라우저에만 저장되는 익명 ID로 시작합니다.
          </p>

          <section className="mt-5">
            <div className="mb-3 flex items-baseline justify-between">
              <p className="text-[11px] font-extrabold text-muted">관심지역 · 최대 3개</p>
              <span className="font-mono text-[11px] font-semibold text-lime">
                {regions.length}
                <span className="text-faint">/3</span>
              </span>
            </div>
            <RegionPicker selected={regions} onChange={setRegions} />
          </section>

          <section className="mt-5">
            <p className="mb-2.5 text-[11px] font-extrabold text-muted">관심 유형</p>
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

          {save.isError && <p className="mt-4 text-sm text-down">저장에 실패했어요. 다시 시도해 주세요.</p>}
        </div>

        <footer className="flex items-center justify-between gap-4 border-t border-line bg-bg/55 px-6 py-4">
          <p className="font-mono text-[11px] text-faint">익명 ID는 이 브라우저에만 저장 · 가입/로그인 없음</p>
          <Button
            className={cx('h-11 px-6', canStart && 'shadow-[0_8px_24px_rgba(182,245,66,0.2)]')}
            disabled={!canStart || save.isPending}
            onClick={start}
          >
            {save.isPending ? '저장 중…' : '이 설정으로 시작'}
          </Button>
        </footer>
      </section>
    </div>
  )
}
