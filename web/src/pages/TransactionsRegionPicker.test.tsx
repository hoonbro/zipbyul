import { fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import Transactions from './Transactions'

vi.mock('../lib/hooks', () => ({
  usePreferences: () => ({
    data: { watchRegions: [{ guName: '송파구', sidoName: '서울' }] },
  }),
  useRecentTransactions: () => ({
    data: { items: [], totalCount: 0, notice: null },
    isLoading: false,
    isError: false,
    refetch: vi.fn(),
  }),
  useWatchComplexes: () => ({ data: [], isLoading: false }),
  useRegionGroups: () => ({
    data: {
      sidos: [
        {
          sidoCode: '11',
          sidoName: '서울',
          regions: [{ bjdCode: '11710', guName: '송파구', transactionCount: 1047 }],
        },
      ],
    },
  }),
  useRegions: () => ({ data: [], isLoading: false }),
}))

describe('Transactions region picker', () => {
  it('renders outside the sticky blur container and applies a region choice', () => {
    render(
      <MemoryRouter initialEntries={['/transactions']}>
        <Transactions />
      </MemoryRouter>,
    )

    fireEvent.click(screen.getByRole('button', { name: /송파구/ }))

    const overlay = [...document.body.children].find((element) =>
      element.matches('.fixed.inset-0.z-50.flex'),
    ) as HTMLElement | undefined
    expect(overlay).toBeDefined()
    expect(overlay?.parentElement).toBe(document.body)

    fireEvent.click(within(overlay!).getByRole('button', { name: /서울 전체/ }))
    fireEvent.click(within(overlay!).getByRole('button', { name: '적용' }))

    expect(screen.queryByText('내 관심지역')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /서울 전체/ })).toBeInTheDocument()
  })
})
