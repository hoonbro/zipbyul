import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { RegionPicker } from '../components/RegionPicker'
import { Button, cx, FilterChip } from '../components/ui'
import { DEFAULT_ALERT_LEVEL, INTEREST_TYPES } from '../lib/constants'
import { PUSH_STATUS_TEXT, registerPush } from '../lib/firebase'
import { useSavePreferences } from '../lib/hooks'

/** M1/O1 온보딩(지역+관심유형) → P1 알림 권한 프라임 2단계. */
export default function Onboarding() {
  const navigate = useNavigate()
  const save = useSavePreferences()

  const [step, setStep] = useState(0)
  const [regions, setRegions] = useState<string[]>([])
  const [interests, setInterests] = useState<string[]>([])
  const [pushError, setPushError] = useState<string | null>(null)

  const toggleInterest = (code: string) =>
    setInterests((s) => (s.includes(code) ? s.filter((v) => v !== code) : [...s, code]))

  const canAdvance = regions.length > 0 && interests.length > 0

  const finish = (allowPush: boolean) => {
    setPushError(null)
    save.mutate(
      {
        alertLevel: DEFAULT_ALERT_LEVEL,
        interestTypes: interests,
        watchRegions: regions.map((guName) => ({ guName })),
        dndStart: '22:00',
        dndEnd: '08:00',
      },
      {
        onSuccess: async () => {
          if (allowPush) {
            const result = await registerPush()
            if (!result.ok) {
              setPushError(PUSH_STATUS_TEXT[result.status])
              return
            }
          }
          navigate('/', { replace: true })
        },
      },
    )
  }

  return (
    <div className="mx-auto flex h-full w-full max-w-[720px] flex-col bg-bg">
      {/* header — 진행 표시 */}
      <div className="flex-none px-[22px] pb-3.5 pt-[calc(env(safe-area-inset-top)_+_8px)]">
        <div className="mb-4 flex items-center gap-2.5">
          {step > 0 && (
            <button
              type="button"
              onClick={() => setStep(0)}
              className="flex h-[30px] w-[30px] items-center justify-center rounded-btn bg-surface-2 text-[17px] text-muted"
            >
              ‹
            </button>
          )}
          <span className="font-mono text-xs tracking-[0.08em] text-faint">{step + 1} / 2</span>
          <span className="ml-auto rounded-tag bg-white/[0.05] px-2 py-0.5 text-[11px] font-bold text-muted">
            가입·로그인 없음
          </span>
        </div>
        <div className="h-1 overflow-hidden rounded-full bg-surface-2">
          <div
            className="h-full rounded-full bg-lime transition-[width] duration-300"
            style={{ width: `${((step + 1) / 2) * 100}%` }}
          />
        </div>
      </div>

      {/* body */}
      <div className="flex-1 overflow-y-auto px-[22px] pb-4 pt-2">
        {step === 0 ? (
          <>
            <h1 className="mb-1.5 text-[26px] font-extrabold leading-snug tracking-tight">
              어느 동네의 기회를
              <br />
              지켜볼까요?
            </h1>
            <p className="mb-6 text-sm leading-relaxed text-muted">
              서울 · 경기에서 선택한 자치구 전체의 공고·마감·실거래를 알려드려요. 최대 3개.
            </p>

            <RegionPicker selected={regions} onChange={setRegions} />

            <div className="mt-7">
              <p className="mb-2.5 text-[11px] font-bold text-muted">관심유형 · 복수 선택</p>
              <div className="flex flex-wrap gap-2">
                {INTEREST_TYPES.map((t) => (
                  <FilterChip
                    key={t.code}
                    selected={interests.includes(t.code)}
                    disabled={!t.available}
                    onClick={() => toggleInterest(t.code)}
                  >
                    {t.label}
                    {!t.available && ' (준비중)'}
                  </FilterChip>
                ))}
              </div>
            </div>
          </>
        ) : (
          <>
            <h1 className="mb-1.5 text-2xl font-extrabold leading-snug tracking-tight">
              놓치면 아까운 순간만
              <br />
              알려드릴게요
            </h1>
            <p className="mb-6 text-[13px] leading-relaxed text-muted">
              기본은 <b className="text-ink">중요 알림만</b> — 별 3개 이상 이벤트만 푸시로 옵니다. 강도는
              설정에서 언제든 바꿀 수 있어요.
            </p>

            {/* 알림 사례 카드 */}
            <div className="flex flex-col gap-2">
              <ExampleCard
                title="접수 마감 D-1 · ★★★★"
                body={`${regions[0] ?? '관심지역'} 공고, 내일 접수 마감`}
              />
              <ExampleCard title="새 실거래 · 관심단지" body="관심단지 84㎡ 매매 등록 — 직전 대비 변동" dim />
            </div>

            <ul className="mt-5 flex flex-col gap-1.5 text-xs leading-relaxed text-muted">
              <li>• 마감 임박 D-3 · D-1 · 당일</li>
              <li>• 관심지역 신규 공고 · 관심단지 실거래</li>
              <li>• 방해 금지 22:00–08:00 기본 적용</li>
            </ul>
          </>
        )}

        {save.isError && <p className="mt-4 text-sm text-down">저장에 실패했어요. 다시 시도해 주세요.</p>}
        {pushError && <p className="mt-4 text-sm text-down">{pushError} 알림을 켜야 다음으로 이동합니다.</p>}
      </div>

      {/* footer CTA */}
      <div className="flex-none px-[22px] pb-[calc(env(safe-area-inset-bottom)_+_14px)] pt-3.5">
        {step === 0 ? (
          <>
            <Button
              className={cx('h-[54px] w-full text-base', canAdvance && 'shadow-[0_8px_24px_rgba(182,245,66,0.25)]')}
              disabled={!canAdvance}
              onClick={() => setStep(1)}
            >
              다음 · 알림 설정
            </Button>
            <p className="mt-2.5 text-center text-xs text-faint">기기에만 저장되는 익명 ID로 시작합니다</p>
          </>
        ) : (
          <>
            <Button
              className="h-[52px] w-full text-base"
              disabled={save.isPending}
              onClick={() => finish(true)}
            >
              {save.isPending ? '저장 중…' : '알림 허용하기'}
            </Button>
            <button
              type="button"
              disabled={save.isPending}
              onClick={() => finish(false)}
              className="mt-2.5 w-full py-2 text-center text-[13px] font-bold text-faint transition hover:text-muted"
            >
              나중에 설정에서 켤게요
            </button>
          </>
        )}
      </div>
    </div>
  )
}

function ExampleCard({ title, body, dim }: { title: string; body: string; dim?: boolean }) {
  return (
    <div className={cx('rounded-card border border-line-card bg-surface px-4 py-3', dim && 'opacity-75')}>
      <p className="font-mono text-xs font-bold text-warn">{title}</p>
      <p className="mt-1 text-[13px] font-bold text-ink-2">{body}</p>
    </div>
  )
}
