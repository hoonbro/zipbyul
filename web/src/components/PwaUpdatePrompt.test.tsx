import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import PwaUpdateNotice from './PwaUpdateNotice'

const pwa = vi.hoisted(() => ({
  setNeedRefresh: vi.fn(),
  updateServiceWorker: vi.fn(() => new Promise<void>(() => {})),
}))

beforeEach(() => {
  pwa.setNeedRefresh.mockReset()
  pwa.updateServiceWorker.mockClear()
})

describe('PwaUpdatePrompt', () => {
  it('applies the waiting service worker', () => {
    render(
      <PwaUpdateNotice
        needRefresh
        onApply={pwa.updateServiceWorker}
        onDismiss={() => pwa.setNeedRefresh(false)}
      />,
    )

    fireEvent.click(screen.getByRole('button', { name: '새 버전 적용' }))

    expect(pwa.updateServiceWorker).toHaveBeenCalledOnce()
    expect(screen.getByRole('button', { name: '적용 중…' })).toBeDisabled()
  })

  it('can be dismissed until the next visit', () => {
    render(
      <PwaUpdateNotice
        needRefresh
        onApply={pwa.updateServiceWorker}
        onDismiss={() => pwa.setNeedRefresh(false)}
      />,
    )

    fireEvent.click(screen.getByRole('button', { name: '나중에' }))

    expect(pwa.setNeedRefresh).toHaveBeenCalledWith(false)
  })

  it('dismisses the notice when the update request finishes without a reload', async () => {
    pwa.updateServiceWorker.mockResolvedValueOnce()
    render(
      <PwaUpdateNotice
        needRefresh
        onApply={pwa.updateServiceWorker}
        onDismiss={() => pwa.setNeedRefresh(false)}
      />,
    )

    fireEvent.click(screen.getByRole('button', { name: '새 버전 적용' }))

    await waitFor(() => expect(pwa.setNeedRefresh).toHaveBeenCalledWith(false))
  })
})
