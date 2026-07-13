import { act, fireEvent, render } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { SheetShell } from './Sheet'

Object.defineProperty(window, 'matchMedia', {
  configurable: true,
  value: () => ({ matches: false }),
})

afterEach(() => {
  vi.useRealTimers()
})

describe('SheetShell drag dismiss', () => {
  it('returns to its position after a short downward drag', () => {
    const onClose = vi.fn()
    const { container } = render(<SheetShell onClose={onClose}>필터 내용</SheetShell>)
    const handle = container.querySelector<HTMLElement>('[data-sheet-drag-handle]')!
    const sheet = handle.parentElement as HTMLElement

    fireEvent.pointerDown(handle, { pointerId: 1, clientY: 100 })
    fireEvent.pointerMove(handle, { pointerId: 1, clientY: 118 })
    fireEvent.pointerUp(handle, { pointerId: 1, clientY: 118 })

    expect(onClose).not.toHaveBeenCalled()
    expect(sheet.style.transform).toBe('')
  })

  it('closes after dragging past the dismiss distance', () => {
    vi.useFakeTimers()
    const onClose = vi.fn()
    const { container } = render(<SheetShell onClose={onClose}>필터 내용</SheetShell>)
    const handle = container.querySelector<HTMLElement>('[data-sheet-drag-handle]')!

    fireEvent.pointerDown(handle, { pointerId: 1, clientY: 100 })
    fireEvent.pointerMove(handle, { pointerId: 1, clientY: 190 })
    fireEvent.pointerUp(handle, { pointerId: 1, clientY: 190 })

    expect(onClose).not.toHaveBeenCalled()
    act(() => vi.advanceTimersByTime(DISMISS_DURATION_FOR_TEST))
    expect(onClose).toHaveBeenCalledOnce()
  })
})

const DISMISS_DURATION_FOR_TEST = 200
