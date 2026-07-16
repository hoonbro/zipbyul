import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { PartialFailureToast } from './PartialFailureToast'

describe('PartialFailureToast', () => {
  it('can be dismissed', () => {
    render(<PartialFailureToast onRetry={vi.fn()} />)

    fireEvent.click(screen.getByRole('button', { name: '오류 알림 닫기' }))

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('shows retry progress and closes after the retry finishes', async () => {
    let finishRetry: (() => void) | undefined
    const onRetry = vi.fn(
      () =>
        new Promise<void>((resolve) => {
          finishRetry = resolve
        }),
    )
    render(<PartialFailureToast onRetry={onRetry} />)

    fireEvent.click(screen.getByRole('button', { name: '재시도' }))

    expect(onRetry).toHaveBeenCalledOnce()
    expect(screen.getByRole('button', { name: '재시도 중…' })).toBeDisabled()

    finishRetry?.()
    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument())
  })
})
