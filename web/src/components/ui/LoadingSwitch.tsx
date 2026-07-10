import { useEffect, useState, type ReactNode } from 'react'
import { Spinner } from './Spinner'

/** 로딩 표시 — 스켈레톤으로 시작, 3초 이상 지연 시 스피너+문구로 전환 (팔레트 §14). */
export function LoadingSwitch({ skeleton }: { skeleton: ReactNode }) {
  const [slow, setSlow] = useState(false)
  useEffect(() => {
    const t = setTimeout(() => setSlow(true), 3000)
    return () => clearTimeout(t)
  }, [])
  if (!slow) return <>{skeleton}</>
  return (
    <div className="flex flex-col items-center gap-3 py-12">
      <Spinner />
      <p className="text-xs text-muted">불러오는 중</p>
    </div>
  )
}
