import { AlertTriangle } from 'lucide-react'
import { Link, useRouteError } from 'react-router-dom'
import { useQueryClient } from '@tanstack/react-query'
import { ApiError } from '../lib/api'
import { Button, IconBox } from './ui'
import type { SourceStatusItem } from '../lib/types'

function fmtTime(d: Date): string {
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  return d.toDateString() === new Date().toDateString() ? `오늘 ${hm}` : `${d.getMonth() + 1}/${d.getDate()} ${hm}`
}

/** X1 서버 오류 — 콘텐츠 영역 대체. 이미 받아둔 데이터 열람 경로(홈) 유지. */
export default function RouteError() {
  const error = useRouteError()
  const qc = useQueryClient()
  const apiError = error instanceof ApiError ? error : null
  const code = apiError ? `ERR-${apiError.status}` : 'ERR-UNKNOWN'
  const lastCollect = qc
    .getQueryData<SourceStatusItem[]>(['source-status'])
    ?.reduce<string | null>((acc, s) => (s.lastSuccessAt && (!acc || s.lastSuccessAt > acc) ? s.lastSuccessAt : acc), null)

  return (
    <div className="flex h-full flex-col items-center justify-center bg-bg p-6">
      <div className="w-full max-w-[720px] rounded-card border border-line-card bg-surface p-7">
        <div className="flex flex-col items-center py-10 text-center">
          <IconBox size={64} tone="error" className="mb-[18px]">
            <AlertTriangle strokeWidth={1.8} />
          </IconBox>
          <p className="mb-1.5 text-[17px] font-extrabold text-ink">데이터를 불러오지 못했어요</p>
          <p className="mb-5 text-[13px] leading-[1.6] text-muted">
            일시적인 서버 문제입니다. 이미 받아둔 데이터는 그대로 볼 수 있어요.
            <br />
            <span className="font-mono text-[11px] font-medium text-faint">
              {code} · {fmtTime(new Date())}
            </span>
          </p>
          <div className="flex gap-2">
            <Button onClick={() => window.location.reload()}>다시 시도</Button>
            <Link
              to="/"
              className="inline-flex h-10 items-center justify-center rounded-btn border border-line-input px-4 text-[13px] font-semibold text-muted transition hover:bg-surface-2"
            >
              마지막 데이터 보기
            </Link>
          </div>
        </div>
        <div className="flex items-center gap-7 border-t border-line pt-3.5 font-mono text-xs font-medium text-faint">
          <span className="flex items-center gap-[7px]">
            <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-down" />
            {apiError ? '서빙 API 응답 없음' : '화면 처리 오류'}
          </span>
          {lastCollect && <span>마지막 정상 수집 {fmtTime(new Date(lastCollect))}</span>}
        </div>
      </div>
    </div>
  )
}
