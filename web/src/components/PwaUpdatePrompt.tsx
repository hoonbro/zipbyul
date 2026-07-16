import { useCallback, useEffect, useRef } from 'react'
import { useRegisterSW } from 'virtual:pwa-register/react'
import PwaUpdateNotice from './PwaUpdateNotice'

const UPDATE_CHECK_INTERVAL_MS = 60 * 60 * 1000

export default function PwaUpdatePrompt() {
  const registrationRef = useRef<ServiceWorkerRegistration | undefined>(undefined)
  const rememberRegistration = useCallback((_url: string, registration: ServiceWorkerRegistration | undefined) => {
    registrationRef.current = registration
  }, [])
  const {
    needRefresh: [needRefresh, setNeedRefresh],
    updateServiceWorker,
  } = useRegisterSW({ immediate: true, onRegisteredSW: rememberRegistration })

  useEffect(() => {
    const checkForUpdate = () => {
      if (document.visibilityState === 'visible') void registrationRef.current?.update()
    }
    window.addEventListener('focus', checkForUpdate)
    document.addEventListener('visibilitychange', checkForUpdate)
    const timer = window.setInterval(checkForUpdate, UPDATE_CHECK_INTERVAL_MS)
    return () => {
      window.removeEventListener('focus', checkForUpdate)
      document.removeEventListener('visibilitychange', checkForUpdate)
      window.clearInterval(timer)
    }
  }, [])

  return (
    <PwaUpdateNotice
      needRefresh={needRefresh}
      onApply={() => updateServiceWorker(true)}
      onDismiss={() => setNeedRefresh(false)}
    />
  )
}
