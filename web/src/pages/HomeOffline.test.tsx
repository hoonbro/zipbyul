import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import Home from './Home'

const state = vi.hoisted(() => ({
  online: false,
  refetch: vi.fn(),
}))

vi.mock('../lib/hooks', () => ({
  useFeedHome: () => ({
    data: undefined,
    isLoading: true,
    isError: false,
    refetch: state.refetch,
  }),
  useOnline: () => state.online,
  useSourceStatus: () => ({ data: undefined }),
  useWatchComplexes: () => ({ data: [], isLoading: false }),
}))

describe('Home offline empty cache', () => {
  beforeEach(() => {
    state.online = false
    state.refetch.mockReset()
  })

  it('로딩 화면 대신 캐시 없음 안내를 즉시 표시한다', () => {
    render(
      <MemoryRouter>
        <Home />
      </MemoryRouter>,
    )

    expect(screen.getByText('인터넷 연결이 끊겼어요')).toBeInTheDocument()
    expect(screen.getByText(/연결되면 자동으로 최신 데이터를 받아옵니다/)).toBeInTheDocument()
  })

  it('지금 다시 연결 버튼으로 수동 재조회를 실행한다', () => {
    render(
      <MemoryRouter>
        <Home />
      </MemoryRouter>,
    )

    fireEvent.click(screen.getByRole('button', { name: '지금 다시 연결' }))
    expect(state.refetch).toHaveBeenCalledOnce()
  })
})
