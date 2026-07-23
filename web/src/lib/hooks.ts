import { useSyncExternalStore } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { apiFetch } from './api'
import { getAnonymousId } from './anonymousUser'
import type {
  AnnouncementDetail,
  AnnouncementList,
  CalendarItem,
  ComplexDetail,
  ComplexSearchResponse,
  ComplexSummaryItem,
  DataPreview,
  FeedHome,
  HousePriceOutlook,
  NotificationLogItem,
  Preferences,
  RecentTransaction,
  RegionGroups,
  RegionItem,
  RegionSummaryItem,
  SelfIndex,
  SourceStatusItem,
} from './types'

/** 지역범위 4단 (F3/F4·RG5/RG6) */
export type RegionScope = 'WATCH' | 'SEOUL' | 'GYEONGGI' | 'ALL'

export function useFeedHome() {
  const anonymousId = getAnonymousId()
  return useQuery({
    queryKey: ['feed', 'home', anonymousId],
    queryFn: () => apiFetch<FeedHome>('/v1/feed/home', { withAnonymousId: true }),
    staleTime: 0,
    refetchOnMount: 'always',
    refetchOnReconnect: true,
  })
}

export function usePreferences() {
  return useQuery({
    queryKey: ['preferences'],
    queryFn: () => apiFetch<Preferences>('/v1/preferences', { withAnonymousId: true }),
  })
}

export interface SavePreferencesInput {
  alertLevel: string
  interestTypes: string[]
  watchRegions: { guName: string }[]
  txAlertOptin?: boolean
  dailyDigestEnabled?: boolean
  dailyDigestTime?: string | null
  dndStart?: string | null
  dndEnd?: string | null
}

export function useSavePreferences() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (input: SavePreferencesInput) =>
      apiFetch<Preferences>('/v1/preferences', {
        method: 'PUT',
        body: input,
        withAnonymousId: true,
      }),
    onSuccess: (data) => {
      qc.setQueryData(['preferences'], data)
      qc.invalidateQueries({ queryKey: ['feed'] })
      qc.invalidateQueries({ queryKey: ['watch'] })
    },
  })
}

export function useHousePriceOutlook(region = 'SEOUL') {
  const qs = new URLSearchParams({ region })
  return useQuery({
    queryKey: ['market-index', 'house-price-outlook', region],
    queryFn: () => apiFetch<HousePriceOutlook>(`/v1/market-index/house-price-outlook?${qs.toString()}`),
  })
}

/** 자체 산출 지수(Y1/RG4) — 데이터 없으면 503, 재시도 안 함. */
export function useSelfIndex(indexCode: 'MARKET_TEMP' | 'JEONSE_TEMP', region: string, range = '12w') {
  const path = indexCode === 'MARKET_TEMP' ? 'market-temp' : 'jeonse-temp'
  return useQuery({
    queryKey: ['market-index', path, region, range],
    retry: false,
    queryFn: () =>
      apiFetch<SelfIndex>(`/v1/market-index/${path}?region=${region}&range=${range}`),
  })
}

export interface CalendarParams {
  from?: string
  to?: string
  type?: string
  types?: string[]
  region?: string
  scope?: RegionScope
}

export function useCalendar(params: CalendarParams) {
  const qs = new URLSearchParams()
  if (params.from) qs.set('from', params.from)
  if (params.to) qs.set('to', params.to)
  if (params.type) qs.set('type', params.type)
  for (const t of params.types ?? []) qs.append('types', t)
  if (params.region) qs.set('region', params.region)
  if (params.scope) qs.set('scope', params.scope)
  const query = qs.toString()
  return useQuery({
    queryKey: ['calendar', params],
    queryFn: () =>
      apiFetch<CalendarItem[]>(`/v1/calendar${query ? `?${query}` : ''}`, {
        withAnonymousId: params.scope === 'WATCH',
      }),
    staleTime: 0,
    refetchOnMount: 'always',
  })
}

export interface AnnouncementParams {
  region?: string
  regions?: string[]
  scope?: RegionScope
  supplyType?: string
  supplyTypes?: string[]
  presentationType?: 'SALE' | 'COMPLEX_RENTAL' | 'SCATTERED_RENTAL'
  supplyCountMin?: number
  supplyCountMax?: number
  marginGrades?: string[]
  status?: 'OPEN' | 'UPCOMING' | 'CLOSED'
  deadlineWithin?: number
  page?: number
  size?: number
}

export function useAnnouncements(params: AnnouncementParams) {
  const qs = new URLSearchParams()
  if (params.region) qs.set('region', params.region)
  for (const r of params.regions ?? []) qs.append('regions', r)
  if (params.scope) qs.set('scope', params.scope)
  if (params.supplyType) qs.set('supplyType', params.supplyType)
  for (const s of params.supplyTypes ?? []) qs.append('supplyTypes', s)
  if (params.presentationType) qs.set('presentationType', params.presentationType)
  if (params.supplyCountMin != null) qs.set('supplyCountMin', String(params.supplyCountMin))
  if (params.supplyCountMax != null) qs.set('supplyCountMax', String(params.supplyCountMax))
  for (const g of params.marginGrades ?? []) qs.append('marginGrades', g)
  if (params.status) qs.set('status', params.status)
  if (params.deadlineWithin != null) qs.set('deadlineWithin', String(params.deadlineWithin))
  if (params.page != null) qs.set('page', String(params.page))
  if (params.size != null) qs.set('size', String(params.size))
  const query = qs.toString()
  return useQuery({
    queryKey: ['announcements', params],
    queryFn: () =>
      apiFetch<AnnouncementList>(`/v1/announcements${query ? `?${query}` : ''}`, {
        withAnonymousId: params.scope === 'WATCH',
      }),
    staleTime: 0,
    refetchOnMount: 'always',
  })
}

export function useAnnouncement(id: number) {
  return useQuery({
    queryKey: ['announcement', id],
    queryFn: () => apiFetch<AnnouncementDetail>(`/v1/announcements/${id}`),
    staleTime: 0,
    refetchOnMount: 'always',
  })
}

export function useDeleteMyData() {
  return useMutation({
    mutationFn: () => apiFetch<void>('/v1/me/data', { method: 'DELETE', withAnonymousId: true }),
  })
}

export function useWatchSummary() {
  return useQuery({
    queryKey: ['watch', 'summary'],
    queryFn: () => apiFetch<RegionSummaryItem[]>('/v1/watch/regions/summary', { withAnonymousId: true }),
  })
}

export function useWatchComplexes() {
  return useQuery({
    queryKey: ['watch', 'complexes'],
    queryFn: () => apiFetch<ComplexSummaryItem[]>('/v1/watch/complexes', { withAnonymousId: true }),
  })
}

export function useComplexSearch(gu: string | null, q: string) {
  const term = q.trim()
  return useQuery({
    queryKey: ['complexes', gu, term],
    enabled: term.length >= 2,
    queryFn: ({ signal }) => {
      const qs = new URLSearchParams({ q: term })
      if (gu) qs.set('gu', gu)
      return apiFetch<ComplexSearchResponse>(`/v1/complexes?${qs.toString()}`, { signal })
    },
  })
}

export function useComplexDetail(gu: string | null, norm: string | null) {
  return useQuery({
    queryKey: ['complex-detail', gu, norm],
    enabled: !!gu && !!norm,
    queryFn: () => {
      const qs = new URLSearchParams({ gu: gu!, norm: norm! })
      return apiFetch<ComplexDetail>(`/v1/complexes/detail?${qs.toString()}`)
    },
  })
}

export function useAddWatchComplex() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (input: { guName: string; complexNorm: string; displayName: string }) =>
      apiFetch<void>('/v1/watch/complexes', { method: 'POST', body: input, withAnonymousId: true }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['watch', 'complexes'] }),
  })
}

export function useRemoveWatchComplex() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (input: { guName: string; complexNorm: string }) => {
      const qs = new URLSearchParams({ guName: input.guName, complexNorm: input.complexNorm })
      return apiFetch<void>(`/v1/watch/complexes?${qs.toString()}`, {
        method: 'DELETE',
        withAnonymousId: true,
      })
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: ['watch', 'complexes'] }),
  })
}

export function useUpdateWatchComplexAlert() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (input: { guName: string; complexNorm: string; txAlertEnabled: boolean }) => {
      const qs = new URLSearchParams({ guName: input.guName, complexNorm: input.complexNorm })
      return apiFetch<void>(`/v1/watch/complexes/alert?${qs.toString()}`, {
        method: 'PATCH',
        body: { txAlertEnabled: input.txAlertEnabled },
        withAnonymousId: true,
      })
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: ['watch', 'complexes'] }),
  })
}

export function useRegions(gu: string | null) {
  return useQuery({
    queryKey: ['regions', gu],
    enabled: !!gu,
    queryFn: () => apiFetch<RegionItem[]>(`/v1/regions?gu=${encodeURIComponent(gu!)}`),
  })
}

export interface RecentTransactionParams {
  region?: string
  dong?: string
  bjdCode?: string
  bjdCodes?: string[]
  scope?: RegionScope
  tradeType?: string
  propertyTypes?: ('APARTMENT' | 'OFFICETEL' | 'MULTI_FAMILY')[]
  householdCountMin?: number
  householdCountMax?: number
  areaMin?: number
  areaMax?: number
  priceMin?: number
  priceMax?: number
  floorMin?: number
  floorMax?: number
  buildYearMin?: number
  buildYearMax?: number
  contractFrom?: string
  contractTo?: string
  recentDays?: number
  rentMin?: number
  rentMax?: number
  sortConverted?: boolean
}

export function useRecentTransactions(params: RecentTransactionParams) {
  const qs = new URLSearchParams()
  if (params.region) qs.set('region', params.region)
  if (params.dong) qs.set('dong', params.dong)
  if (params.bjdCode) qs.set('bjdCode', params.bjdCode)
  for (const code of params.bjdCodes ?? []) qs.append('bjdCodes', code)
  if (params.scope) qs.set('scope', params.scope)
  if (params.tradeType) qs.set('tradeType', params.tradeType)
  for (const type of params.propertyTypes ?? []) qs.append('propertyTypes', type)
  if (params.householdCountMin != null) qs.set('householdCountMin', String(params.householdCountMin))
  if (params.householdCountMax != null) qs.set('householdCountMax', String(params.householdCountMax))
  if (params.areaMin != null) qs.set('areaMin', String(params.areaMin))
  if (params.areaMax != null) qs.set('areaMax', String(params.areaMax))
  if (params.priceMin != null) qs.set('priceMin', String(params.priceMin))
  if (params.priceMax != null) qs.set('priceMax', String(params.priceMax))
  if (params.floorMin != null) qs.set('floorMin', String(params.floorMin))
  if (params.floorMax != null) qs.set('floorMax', String(params.floorMax))
  if (params.buildYearMin != null) qs.set('buildYearMin', String(params.buildYearMin))
  if (params.buildYearMax != null) qs.set('buildYearMax', String(params.buildYearMax))
  if (params.contractFrom) qs.set('contractFrom', params.contractFrom)
  if (params.contractTo) qs.set('contractTo', params.contractTo)
  if (params.recentDays != null) qs.set('recentDays', String(params.recentDays))
  if (params.rentMin != null) qs.set('rentMin', String(params.rentMin))
  if (params.rentMax != null) qs.set('rentMax', String(params.rentMax))
  if (params.sortConverted) qs.set('sortConverted', 'true')
  const query = qs.toString()
  return useQuery({
    queryKey: ['transactions', 'recent', params],
    queryFn: () =>
      apiFetch<{ items: RecentTransaction[]; totalCount: number; notice: string }>(
        `/v1/transactions/recent${query ? `?${query}` : ''}`,
        { withAnonymousId: params.scope === 'WATCH' },
      ),
  })
}

function subscribeOnline(cb: () => void) {
  window.addEventListener('online', cb)
  window.addEventListener('offline', cb)
  return () => {
    window.removeEventListener('online', cb)
    window.removeEventListener('offline', cb)
  }
}

/** X3 오프라인 감지 — online/offline 이벤트 구독 */
export function useOnline() {
  return useSyncExternalStore(subscribeOnline, () => navigator.onLine, () => true)
}

export function useSourceStatus() {
  return useQuery({
    queryKey: ['source-status'],
    queryFn: () => apiFetch<SourceStatusItem[]>('/v1/source-status'),
  })
}

/** 삭제 프리뷰(D1/D2) — 다이얼로그 열릴 때만 조회 */
export function useDataPreview(enabled: boolean) {
  return useQuery({
    queryKey: ['me', 'data-preview'],
    enabled,
    queryFn: () => apiFetch<DataPreview>('/v1/me/data', { withAnonymousId: true }),
  })
}

/** 시/도 계층 지역 목록(RG1/RG2·온보딩) — gu 없이 /v1/regions 호출 */
export function useRegionGroups() {
  return useQuery({
    queryKey: ['regions', 'groups'],
    queryFn: () => apiFetch<RegionGroups>('/v1/regions'),
  })
}

export function useNotifications() {
  return useQuery({
    queryKey: ['notifications'],
    queryFn: () => apiFetch<NotificationLogItem[]>('/v1/notifications', { withAnonymousId: true }),
  })
}
