import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import AnnouncementDetail from './AnnouncementDetail'

const state = vi.hoisted(() => ({
  refetch: vi.fn(),
}))

vi.mock('../lib/hooks', () => ({
  useAnnouncement: () => ({
    data: {
      id: 26341,
      pblancNo: '0000061128',
      title: '역곡지구 하우스토리 입주자모집공고',
      supplyType: 'PUBLIC_SALE',
      regionName: '부천시',
      applyStart: '2026-07-10',
      applyEnd: '2026-07-23',
      winnerAnnounceDate: null,
      contractDate: null,
      sourceName: 'LH 분양임대공고',
      sourceUrl: null,
      priceCap: true,
      summary: {},
      margin: null,
    },
    isLoading: false,
    isError: false,
    refetch: state.refetch,
  }),
}))

describe('AnnouncementDetail', () => {
  it('legacy 안전마진 영역을 렌더링하지 않고 원천 특징만 표시한다', () => {
    render(
      <MemoryRouter initialEntries={['/announcements/26341']}>
        <Routes>
          <Route path="/announcements/:id" element={<AnnouncementDetail />} />
        </Routes>
      </MemoryRouter>,
    )

    expect(screen.queryByText('안전마진')).not.toBeInTheDocument()
    expect(screen.getByText('분양가상한제')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeInTheDocument()
  })
})
