import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import StatusBanners from './StatusBanners'

vi.mock('../lib/hooks', () => ({
  useOnline: () => true,
  useSourceStatus: () => ({
    data: [
      {
        sourceCode: 'ECOS',
        name: '한국은행 ECOS',
        grade: 'A',
        lastSuccessAt: '2020-01-01T09:00:00+09:00',
        displayAvailable: true,
      },
    ],
  }),
}))

describe('StatusBanners halted-source details', () => {
  it('opens source impact details and closes them', () => {
    render(<StatusBanners />)

    fireEvent.click(screen.getByRole('button', { name: '상태 보기' }))

    expect(screen.getByRole('dialog', { name: '소스 수집 상태' })).toBeInTheDocument()
    expect(screen.getByText('새 감지 · 최신 정보 · 알림')).toBeInTheDocument()
    expect(screen.getByText('마지막 성공')).toBeInTheDocument()

    const close = screen.getByRole('button', { name: '상태 상세 닫기' })
    expect(close).toHaveFocus()
    fireEvent.click(close)
    expect(screen.queryByRole('dialog', { name: '소스 수집 상태' })).not.toBeInTheDocument()
  })
})
