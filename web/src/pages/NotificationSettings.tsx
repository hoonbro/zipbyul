import { useState, type ReactNode } from 'react'
import { Link } from 'react-router-dom'
import { Trash2 } from 'lucide-react'
import PushSetup from '../components/PushSetup'
import { NotificationInbox } from './Notifications'
import { Button, Checkbox, cx, Skeleton, Toggle } from '../components/ui'
import { ALERT_LEVELS } from '../lib/constants'
import {
  useDataPreview,
  useDeleteMyData,
  usePreferences,
  useSavePreferences,
} from '../lib/hooks'
import { clearAnonymousId } from '../lib/anonymousUser'
import type { DataPreview, Preferences } from '../lib/types'

const hhmm = (t: string | null) => (t ? t.slice(0, 5) : '')
const orNull = (s: string) => (s ? s : null)
const maskId = (id: string) => `${id.slice(0, 4)}…${id.slice(-4)}`

const timeInput =
  'rounded-inner border border-line-input bg-bg px-2 py-1 font-mono text-sm text-ink [color-scheme:dark]'

/** W8/M10 설정 — 관심 설정·알림 강도 5종·알림 옵션 + D1/D2 삭제 다이얼로그. */
export default function NotificationSettings() {
  const prefs = usePreferences()

  return (
    <div className="flex w-full flex-col gap-6">
      <div>
        <h1 className="text-[22px] font-extrabold tracking-tight">설정</h1>
        <p className="mt-1 font-mono text-[11px] text-faint">
          {prefs.data ? `익명 ID ${maskId(prefs.data.anonymousId)} · 가입 없음` : '익명 설정 확인 중'}
        </p>
      </div>

      <div className="flex flex-col gap-6 lg:grid lg:grid-cols-[minmax(0,1fr)_420px] lg:items-start lg:gap-7">
        <div className="flex min-w-0 flex-col gap-6">
          {prefs.data ? (
            <SettingsForm prefs={prefs.data} />
          ) : (
            <div className="flex flex-col gap-3">
              <Skeleton className="h-36 rounded-card" />
              <Skeleton className="h-64 rounded-card" />
            </div>
          )}

          <DangerZone />
        </div>

        <aside className="hidden min-w-0 lg:sticky lg:top-6 lg:block lg:max-h-[calc(100dvh-160px)] lg:overflow-y-auto lg:pr-1">
          <NotificationInbox embedded />
        </aside>
      </div>
    </div>
  )
}

/** D1/D2 — 삭제 프리뷰 카운트 + 체크 후 활성화 + 완료 시 온보딩 이동. */
function DangerZone() {
  const [open, setOpen] = useState(false)
  const [confirmed, setConfirmed] = useState(false)
  const preview = useDataPreview(open)
  const del = useDeleteMyData()

  const remove = () =>
    del.mutate(undefined, {
      onSuccess: () => {
        clearAnonymousId()
        localStorage.removeItem('jb_device_id')
        window.location.href = '/'
      },
    })

  return (
    <section className="rounded-card border border-down/25 bg-down/5 px-4 py-3.5">
      <div className="flex items-center justify-between gap-3">
        <div>
          <p className="text-sm font-extrabold text-down">내 데이터 삭제</p>
          <p className="mt-1 text-[11px] text-faint">설정·기기·관심지역·알림 이력을 즉시 제거합니다.</p>
        </div>
        <button
          type="button"
          onClick={() => { setConfirmed(false); setOpen(true) }}
          className="shrink-0 rounded-btn border border-down/40 px-3 py-1.5 text-xs font-bold text-down transition hover:bg-down/10"
        >
          삭제
        </button>
      </div>

      {open && (
        <div
          className="fixed inset-0 z-50 flex items-end justify-center bg-black/60 lg:items-center"
          onClick={() => setOpen(false)}
        >
          <div
            className="w-full rounded-t-card border-t border-line-float bg-surface px-5 pb-8 pt-3 lg:max-w-[420px] lg:rounded-card lg:border lg:pb-6"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="mx-auto mb-4 h-1 w-10 rounded-full bg-line-float lg:hidden" />
            <div className="mb-3 flex h-12 w-12 items-center justify-center rounded-[14px] border border-down/25 bg-down/7 text-down">
              <Trash2 size={20} strokeWidth={1.8} />
            </div>
            <h2 className="text-[17px] font-extrabold">내 데이터를 모두 삭제할까요?</h2>
            <p className="mt-1.5 text-[13px] leading-relaxed text-muted">
              집별은 계정이 없어 삭제 후 복구할 방법이 없습니다. 아래 항목이 서버에서 즉시 제거됩니다.
            </p>
            {preview.data ? (
              <DeletePreviewList data={preview.data} />
            ) : preview.isError ? (
              <p className="mt-4 rounded-inner border border-down/25 bg-down/7 px-4 py-3 text-[13px] text-down">
                삭제 대상을 불러오지 못했어요. 잠시 후 다시 시도해 주세요.
              </p>
            ) : (
              <Skeleton className="mt-4 h-20 rounded-inner" />
            )}
            <label className="mt-4 flex items-center gap-2.5 text-[13px] font-bold text-ink-2">
              <Checkbox checked={confirmed} onChange={(e) => setConfirmed(e.target.checked)} />
              모두 삭제되며 복구할 수 없음을 이해했어요
            </label>
            <div className="mt-5 flex flex-col gap-2">
              <button
                type="button"
                disabled={!confirmed || del.isPending}
                onClick={remove}
                className="flex h-12 w-full items-center justify-center rounded-btn bg-down text-[15px] font-extrabold text-bg transition active:scale-[.97] disabled:pointer-events-none disabled:opacity-35"
              >
                {del.isPending ? '삭제 중…' : '영구 삭제'}
              </button>
              <Button variant="secondary" size="cta" className="w-full" onClick={() => setOpen(false)}>
                취소
              </Button>
            </div>
            <p className="mt-3 text-center text-[11px] text-faint">완료 후 온보딩 첫 화면으로 이동합니다</p>
          </div>
        </div>
      )}
    </section>
  )
}

function DeletePreviewList({ data }: { data: DataPreview }) {
  const rows = [
    `익명 ID ${data.anonymousIdMasked} · 알림 설정`,
    `등록된 기기 ${data.deviceCount}대 · 푸시 구독`,
    `관심지역 ${data.watchRegionCount}곳 · 관심단지 ${data.watchComplexCount}곳 · 관심유형 ${data.interestTypeCount}종`,
    `알림 이력 ${data.notificationCount}건`,
  ]
  return (
    <ul className="mt-4 flex flex-col gap-2 rounded-inner border border-line-card bg-bg/70 px-4 py-3 text-[12px] text-muted">
      {rows.map((row) => (
        <li key={row} className="flex items-center gap-2.5">
          <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-down" />
          <span>{row}</span>
        </li>
      ))}
    </ul>
  )
}

function Row({ children, to, onClick, last }: { children: ReactNode; to?: string; onClick?: () => void; last?: boolean }) {
  const cls = cx(
    'flex w-full items-center justify-between px-4 py-3.5 text-left transition active:bg-surface-2 lg:hover:bg-surface-2',
    !last && 'border-b border-line',
  )
  if (to) {
    return (
      <Link to={to} className={cls}>
        {children}
      </Link>
    )
  }
  return (
    <button type="button" onClick={onClick} className={cls}>
      {children}
    </button>
  )
}

function SettingsForm({ prefs }: { prefs: Preferences }) {
  const save = useSavePreferences()
  const [alertLevel, setAlertLevel] = useState(prefs.alertLevel)
  const [txOptin, setTxOptin] = useState(prefs.txAlertOptin)
  const [digestOn, setDigestOn] = useState(prefs.dailyDigestEnabled)
  const [digestTime, setDigestTime] = useState(hhmm(prefs.dailyDigestTime) || '08:00')
  const [dndStart, setDndStart] = useState(hhmm(prefs.dndStart))
  const [dndEnd, setDndEnd] = useState(hhmm(prefs.dndEnd))

  const submit = () =>
    save.mutate({
      alertLevel,
      interestTypes: prefs.interestTypes,
      watchRegions: prefs.watchRegions.map((r) => ({ guName: r.guName, bjdCode: r.bjdCode })),
      txAlertOptin: txOptin,
      dailyDigestEnabled: digestOn,
      dailyDigestTime: orNull(digestTime),
      dndStart: orNull(dndStart),
      dndEnd: orNull(dndEnd),
    })

  return (
    <>
      {/* 알림 강도 5종 */}
      <section>
        <h2 className="mb-3 text-base font-extrabold tracking-tight">알림 강도</h2>
        <div className="flex flex-col gap-2.5">
          {ALERT_LEVELS.map((a) => {
            const on = alertLevel === a.code
            return (
              <button
                key={a.code}
                type="button"
                onClick={() => setAlertLevel(a.code)}
                className={cx(
                  'flex items-center justify-between gap-3 rounded-card border px-4 py-3.5 text-left transition',
                  on ? 'border-lime/45 bg-lime-tint' : 'border-line-card bg-surface hover:bg-surface-2',
                )}
              >
                <span className="flex flex-col gap-0.5">
                  <span className={cx('text-[15px] font-bold', on ? 'text-lime' : 'text-ink')}>{a.label}</span>
                  <span className="text-[13px] text-muted">{a.desc}</span>
                </span>
                <span
                  className={cx(
                    'flex h-[22px] w-[22px] shrink-0 items-center justify-center rounded-full border-[1.5px]',
                    on ? 'border-lime' : 'border-ghost',
                  )}
                >
                  {on && <span className="h-[11px] w-[11px] rounded-full bg-lime" />}
                </span>
              </button>
            )
          })}
        </div>
      </section>

      {/* 관심 설정 */}
      <section>
        <p className="mb-2 text-[11px] font-bold text-muted">관심 설정</p>
        <div className="overflow-hidden rounded-card border border-line-card bg-surface">
          <Row to="/watch?mode=edit">
            <span className="text-[15px] font-bold">관심지역</span>
            <span className="flex items-center gap-1.5 text-faint">
              <span className="font-mono text-sm text-muted">{prefs.watchRegions.length}개</span>
              <span>›</span>
            </span>
          </Row>
          <Row to="/watch?mode=edit">
            <span className="text-[15px] font-bold">관심단지</span>
            <span className="text-faint">›</span>
          </Row>
          <Row to="/watch?mode=edit">
            <span className="text-[15px] font-bold">관심유형</span>
            <span className="flex items-center gap-1.5 text-faint">
              <span className="font-mono text-sm text-muted">{prefs.interestTypes.length}개</span>
              <span>›</span>
            </span>
          </Row>
          <Row to="/notifications" last>
            <span className="text-[15px] font-bold">알림함</span>
            <span className="text-faint">›</span>
          </Row>
        </div>
      </section>

      <PushSetup />

      {/* 알림 옵션 */}
      <section className="flex flex-col gap-3.5 rounded-card border border-line-card bg-surface p-4">
        <label className="flex items-center justify-between text-sm">
          <span className="font-bold text-ink-2">실거래 즉시 알림</span>
          <Toggle checked={txOptin} onChange={setTxOptin} aria-label="실거래 즉시 알림" />
        </label>
        <label className="flex items-center justify-between text-sm">
          <span className="font-bold text-ink-2">하루 요약</span>
          <Toggle checked={digestOn} onChange={setDigestOn} aria-label="하루 요약" />
        </label>
        {digestOn && (
          <label className="flex items-center justify-between text-sm">
            <span className="text-muted">요약 시각</span>
            <input type="time" value={digestTime} onChange={(e) => setDigestTime(e.target.value)} className={timeInput} />
          </label>
        )}
        <div className="flex items-center justify-between text-sm">
          <span className="font-bold text-ink-2">방해 금지</span>
          <span className="flex items-center gap-1.5">
            <input type="time" value={dndStart} onChange={(e) => setDndStart(e.target.value)} className={timeInput} />
            <span className="text-faint">~</span>
            <input type="time" value={dndEnd} onChange={(e) => setDndEnd(e.target.value)} className={timeInput} />
          </span>
        </div>
      </section>

      <Button size="cta" className="w-full" disabled={save.isPending} onClick={submit}>
        {save.isPending ? '저장 중…' : '저장'}
      </Button>
      {save.isSuccess && <p className="text-center text-xs text-lime">저장됐어요</p>}
      {save.isError && <p className="text-center text-xs text-down">저장에 실패했어요</p>}
    </>
  )
}
