import { useEffect, useState } from 'react'
import { Navigate, Outlet, useLocation } from 'react-router-dom'
import { usePreferences } from '../lib/hooks'
import WebFirstVisitOnboarding from './WebFirstVisitOnboarding'

const ONBOARDING_PATH = '/onboarding'
const O1_DISMISSED_KEY = 'zb_o1_dismissed'

function readDismissed() {
  try {
    return localStorage.getItem(O1_DISMISSED_KEY) === '1'
  } catch {
    return false
  }
}

function writeDismissed() {
  try {
    localStorage.setItem(O1_DISMISSED_KEY, '1')
  } catch {
    // best-effort: private modes can block storage, in-memory state still dismisses this session.
  }
}

/**
 * 첫 실행(관심지역·관심유형 모두 비어있음) 사용자를 온보딩으로 유도한다.
 * 설정을 한 번이라도 채운 사용자는 그대로 통과.
 */
export default function OnboardingGate() {
  const location = useLocation()
  const { data, isLoading, isError } = usePreferences()
  const [dismissed, setDismissed] = useState(readDismissed)
  const [isDesktop, setIsDesktop] = useState(() =>
    typeof window !== 'undefined' ? window.matchMedia('(min-width: 1024px)').matches : false,
  )

  useEffect(() => {
    const media = window.matchMedia('(min-width: 1024px)')
    const update = () => setIsDesktop(media.matches)
    update()
    media.addEventListener('change', update)
    return () => media.removeEventListener('change', update)
  }, [])

  const dismissO1 = () => {
    writeDismissed()
    setDismissed(true)
  }

  if (isLoading) {
    return (
      <div className="flex h-full items-center justify-center text-sm text-muted">
        설정 확인 중…
      </div>
    )
  }

  // 설정 조회 실패 시 막지 않고 진행 (각 화면이 자체 처리)
  const needsOnboarding =
    !isError && data != null && data.interestTypes.length === 0 && data.watchRegions.length === 0
  const forceWebO1 = import.meta.env.DEV && location.pathname === '/' && location.search.includes('o1=1')

  if ((needsOnboarding || forceWebO1) && location.pathname === '/' && isDesktop) {
    return (
      <>
        <Outlet />
        {!dismissed && <WebFirstVisitOnboarding onDismiss={dismissO1} />}
      </>
    )
  }

  if (needsOnboarding && location.pathname !== ONBOARDING_PATH) {
    return <Navigate to={ONBOARDING_PATH} replace />
  }

  return <Outlet />
}
