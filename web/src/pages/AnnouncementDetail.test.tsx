import { render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { describe, expect, it, vi } from 'vitest'
import type { AnnouncementDetail as AnnouncementDetailData } from '../lib/types'
import AnnouncementDetail from './AnnouncementDetail'

const state = vi.hoisted(() => ({
  refetch: vi.fn(),
  data: null as unknown,
}))

vi.mock('../lib/hooks', () => ({
  useAnnouncement: () => ({
    data: state.data,
    isLoading: false,
    isError: false,
    refetch: state.refetch,
  }),
}))

const base: AnnouncementDetailData = {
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
  marginGrade: null,
  marginHouseType: null,
  marginManwon: null,
  priceCap: true,
  presentationType: 'SALE',
  regions: ['부천시'],
  siteCount: 0,
  totalSupplyCount: null,
  minDepositWon: null,
  minMonthlyRentWon: null,
  publishedDate: '2026-07-01',
  bjdCode: null,
  summary: {},
  collectedAt: '2026-07-23T07:40:00+09:00',
  updatedAt: '2026-07-23T07:40:00+09:00',
  margin: null,
  privateMargin: null,
  sites: [],
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/announcements/26341']}>
      <Routes>
        <Route path="/announcements/:id" element={<AnnouncementDetail />} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('AnnouncementDetail', () => {
  it('legacy 안전마진 영역을 렌더링하지 않고 원천 특징만 표시한다', () => {
    state.data = base
    renderPage()

    expect(screen.queryByText('안전마진')).not.toBeInTheDocument()
    expect(screen.getByText('분양가상한제')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeInTheDocument()
  })

  it('개인용 SHADOW 안전마진과 낮은 표본 경고를 함께 표시한다', () => {
    state.data = {
      ...base,
      privateMargin: {
        publicationId: 12,
        calculationDate: '2026-07-31',
        calculatedAt: '2026-07-31T05:30:00+09:00',
        formulaVersion: 'margin-formula-v2.4-shadow-1',
        units: [
          {
            snapshotId: 85,
            houseType: '029.6544A',
            areaM2: 29.65,
            valuationBasis: 'CURRENT_COMPLETED_OWNERSHIP',
            supplyAmountManwon: 41_000,
            pointEstimateManwon: 52_000,
            evidenceP25Manwon: 49_000,
            evidenceP75Manwon: 55_000,
            simplePriceDifferenceManwon: 11_000,
            simplePriceDifferenceRatio: 11_000 / 52_000,
            transactionCount: 8,
            distinctComplexCount: 2,
            unavailableReason: 'INSUFFICIENT_COMPARABLES',
            marketAsOfDate: '2026-06-30',
            evidenceCutoffDate: '2026-06-16',
          },
        ],
      },
    } satisfies AnnouncementDetailData
    renderPage()

    expect(screen.getByRole('heading', { name: '안전마진' })).toBeInTheDocument()
    expect(screen.getByText('개인용 · 검증 전')).toBeInTheDocument()
    expect(screen.getByText('+1억 1,000만')).toBeInTheDocument()
    expect(screen.getByText('표본 8건 · 2단지')).toBeInTheDocument()
    expect(screen.getByText('신뢰 낮음')).toBeInTheDocument()
    expect(screen.getByText(/정식 판정 기준에는 미달/)).toBeInTheDocument()
  })

  it('입주 전 신축은 인접 준공아파트 참고값과 공공분양 제약 경고를 표시한다', () => {
    state.data = {
      ...base,
      privateMargin: {
        publicationId: 24,
        calculationDate: '2026-07-31',
        calculatedAt: '2026-07-31T12:00:00+09:00',
        formulaVersion: 'margin-formula-v2.4-shadow-1',
        units: [
          {
            snapshotId: 86,
            houseType: '059.0000A',
            areaM2: 59,
            valuationBasis: 'COMPLETED_HOME_REFERENCE',
            supplyAmountManwon: 68_238,
            pointEstimateManwon: 143_218,
            evidenceP25Manwon: 120_000,
            evidenceP75Manwon: 154_000,
            simplePriceDifferenceManwon: 74_980,
            simplePriceDifferenceRatio: 0.5235,
            transactionCount: 76,
            distinctComplexCount: 7,
            unavailableReason: 'REFERENCE_ONLY',
            marketAsOfDate: '2026-06-16',
            evidenceCutoffDate: '2026-06-16',
          },
        ],
      },
    } satisfies AnnouncementDetailData
    renderPage()

    expect(screen.getByText('분양가 vs 인접 생활권 준공아파트')).toBeInTheDocument()
    expect(screen.getByText('준공아파트 참고시세')).toBeInTheDocument()
    expect(screen.getByText(/수익공유형 모기지/)).toBeInTheDocument()
    expect(screen.getByText(/확인된 인접 생활권/)).toBeInTheDocument()
  })

  it('다단지 임대 공고의 사이트·주택형·임대 조건을 렌더링한다', () => {
    state.data = {
      ...base,
      supplyType: 'PURCHASE_RENTAL',
      presentationType: 'SCATTERED_RENTAL',
      regionName: '마포구',
      regions: ['마포구', '은평구'],
      siteCount: 2,
      totalSupplyCount: 70,
      minDepositWon: 45_000_000,
      minMonthlyRentWon: 320_000,
      sites: [
        {
          id: 1,
          siteKind: 'COMPLEX',
          name: '강동 행복주택',
          address: '서울특별시 강동구 천호동 123',
          regionName: '강동구',
          dongName: '천호동',
          complexNorm: '강동행복주택',
          offerings: [
            {
              id: 11,
              targetGroup: 'YOUTH',
              houseType: '17A',
              areaM2: 17,
              totalCount: 60,
              supplyCount: 48,
              waitlistCount: null,
              depositMinWon: 45_000_000,
              depositMaxWon: null,
              monthlyRentMinWon: 320_000,
              monthlyRentMaxWon: null,
              termsText: null,
            },
            {
              id: 12,
              targetGroup: 'YOUTH',
              houseType: '29B',
              areaM2: 29.9,
              totalCount: 22,
              supplyCount: 22,
              waitlistCount: null,
              depositMinWon: 72_000_000,
              depositMaxWon: null,
              monthlyRentMinWon: 480_000,
              monthlyRentMaxWon: null,
              termsText: null,
            },
          ],
        },
        {
          id: 2,
          siteKind: 'PROPERTY',
          name: '마포 다가구',
          address: '서울특별시 마포구 아현동 45',
          regionName: '마포구',
          dongName: '아현동',
          complexNorm: null,
          offerings: [],
        },
      ],
    } satisfies AnnouncementDetailData
    renderPage()

    // 헤더: 매물유형 뱃지 + 복수 지역 표기
    expect(screen.getByText('매입·전세임대')).toBeInTheDocument()
    expect(screen.getByText('마포구 외 1곳')).toBeInTheDocument()

    // W3 핵심 정보 카드
    expect(screen.getByText('70세대')).toBeInTheDocument()
    expect(screen.getByText('17·29')).toBeInTheDocument()

    // 사이트 섹션: 단지·개별 물건 카운트와 오퍼링 표
    expect(screen.getByText('공급 위치·주택형')).toBeInTheDocument()
    expect(screen.getByText('단지 1 · 개별 물건 1')).toBeInTheDocument()
    expect(screen.getByText('강동 행복주택')).toBeInTheDocument()
    expect(screen.getByText('17A')).toBeInTheDocument()
    expect(screen.getByText('7,200만')).toBeInTheDocument()
    expect(screen.getByText('48만')).toBeInTheDocument()

    // 일정이 있으면 캘린더에 추가(ICS) 버튼 노출
    expect(screen.getByRole('button', { name: '캘린더에 추가' })).toBeInTheDocument()
  })
})
