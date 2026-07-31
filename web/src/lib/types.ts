// 백엔드 응답 타입 (대표 일부). 전체 계약은 contracts/openapi.yaml 참고.
// 추후 openapi-typescript 코드젠으로 대체 가능.

export interface MarketOutlookCard {
  indexCode: string
  name: string
  region: string
  value: number
  band: string
  baseMonth: string
  sourceName: string
  sourceUrl: string | null
  lastCollectedAt: string
  disclaimer: string
}

export interface UrgentEvent {
  eventId: number
  refId: number
  eventType: string
  title: string
  regionName: string | null
  eventDate: string
  dDay: number
  baseScore: number
  stars: number
  sourceName: string | null
  supplyType: string | null
  priceCap: boolean | null
  marginGrade: string | null
  marginHouseType: string | null
  marginManwon: number | null
  depositManwon: number | null
  winnerAnnounceDate: string | null
}

export interface RegionSummaryItem {
  regionName: string
  sidoName: string | null
  announcementCount: number
  deadlineCount: number
  recentTransactionCount: number
}

export interface ComplexActiveAnnouncement {
  id: number
  title: string
  supplyType: string
  applyStart: string | null
  applyEnd: string | null
}

export interface ComplexSearchItem {
  complexNorm: string
  displayName: string
  guName: string
  dongName: string | null
  buildYear: number | null
  latestSalePriceManwon: number | null
  transactionCount: number
  lastContractDate: string | null
  activeAnnouncement: ComplexActiveAnnouncement | null
}

export interface ComplexSearchResponse {
  items: ComplexSearchItem[]
  suggestions: ComplexSearchItem[]
}

export interface ComplexTrendPoint {
  areaBand: string
  month: string
  medianManwon: number
  count: number
}

export interface ComplexBandSummary {
  areaBand: string
  saleMedianManwon: number | null
  jeonseMedianManwon: number | null
  jeonseRatio: number | null
  gapManwon: number | null
  saleCount: number
  jeonseCount: number
}

export interface ComplexDetail {
  complexNorm: string
  displayName: string
  guName: string
  dongName: string | null
  buildYear: number | null
  householdCount: number | null
  recentTransactionCount: number
  saleTrend: ComplexTrendPoint[]
  bandSummary: ComplexBandSummary[]
  announcements: ComplexActiveAnnouncement[]
  recentTransactions: RecentTransaction[]
}

export interface ComplexSummaryItem {
  complexNorm: string
  displayName: string
  guName: string
  recentTransactionCount: number
  latestSalePriceManwon: number | null
  latestSaleContractDate: string | null
  openAnnouncementCount: number
  txAlertEnabled: boolean
}

export interface DeviceResponse {
  id: number
  deviceToken: string | null
  pushEnabled: boolean
}

export interface NotificationLogItem {
  id: number
  source?: 'LEGACY' | 'V2'
  domainEventId: number | null
  channel: string
  status: string
  finalScore: number | null
  sentAt: string
  title: string | null
  body: string | null
  link?: string | null
  refType?: string | null
  refId?: number | null
  readState?: 'UNREAD' | 'READ' | null
  readAt?: string | null
}

export interface RegionItem {
  bjdCode: string
  guName: string
  dongName: string
}

export interface RecentTransaction {
  transactionId: number
  regionName: string
  dong: string | null
  complexName: string | null
  tradeType: string
  areaM2: number | null
  floor: number | null
  priceManwon: number | null
  priceText: string | null
  contractDate: string | null
  contractMonth: string | null
  firstSeenAt: string
  sourceName: string
  buildYear: number | null
  registeredAt: string | null
  buildingDong: string | null
  dealingType: string | null
  jibun: string | null
  landAreaM2: number | null
  monthlyRentManwon: number | null
  prevPriceManwon: number | null
  prevMonthlyRentManwon: number | null
}

export interface FeedHome {
  baseDate: string
  user: { anonymousId: string; watchRegions: string[]; interestTypes: string[] }
  marketOutlook: MarketOutlookCard | null
  urgentEvents: UrgentEvent[]
  regionSummary: RegionSummaryItem[]
  recentTransactions: RecentTransaction[]
  dataFreshness: {
    lastSuccessfulCollectAt: string | null
    hasPartialFailure: boolean
    notices: string[]
  }
}

export interface HousePriceOutlook {
  indexCode: string
  name: string
  region: string
  current: { baseMonth: string; value: number; band: string; changeFromPrevMonth: number | null }
  history: { baseMonth: string; value: number }[]
  source: { name: string; provider: string; lastCollectedAt: string }
  disclaimer: string
}

export interface SelfIndex {
  indexCode: string
  name: string
  region: string
  regionName: string
  current: { periodStart: string; value: number; band: string; changeFromPrevWeek: number | null }
  history: { periodStart: string; value: number }[]
  lastComputedAt: string
  disclaimer: string
}

export interface CalendarItem {
  eventId: number
  refType: string
  refId: number
  eventType: string
  regionName: string | null
  eventDate: string
  dDay: number
  title: string | null
  supplyType: string | null
  sourceName: string | null
  sourceUrl: string | null
  marginGrade: string | null
  priceCap: boolean | null
  unranked: boolean | null
  currentRate: number | null
}

export interface UnitMargin {
  houseType: string | null
  areaM2: number | null
  supplyCount: number | null
  supplyAmountManwon: number | null
  marketMedianManwon: number | null
  marginManwon: number | null
  marginRatio: number | null
  grade: string
  sampleCount: number
}

export interface AnnouncementMargin {
  announcementId: number
  priceCap: boolean
  unranked: boolean
  representativeGrade: string
  basisRegion: string
  basisMonths: number
  basisLevel: string | null
  units: UnitMargin[]
}

export interface PrivateMarginUnit {
  snapshotId: number
  houseType: string | null
  areaM2: number | null
  valuationBasis: string
  supplyAmountManwon: number | null
  pointEstimateManwon: number | null
  evidenceP25Manwon: number | null
  evidenceP75Manwon: number | null
  simplePriceDifferenceManwon: number | null
  simplePriceDifferenceRatio: number | null
  transactionCount: number
  distinctComplexCount: number
  unavailableReason: string | null
  marketAsOfDate: string | null
  evidenceCutoffDate: string | null
}

export interface PrivateMarginView {
  publicationId: number
  calculationDate: string
  calculatedAt: string
  formulaVersion: string
  units: PrivateMarginUnit[]
}

export interface AnnouncementSummary {
  id: number
  pblancNo: string | null
  title: string | null
  supplyType: string | null
  regionName: string | null
  applyStart: string | null
  applyEnd: string | null
  winnerAnnounceDate: string | null
  sourceName: string
  sourceUrl: string | null
  marginGrade: string | null
  marginHouseType: string | null
  marginManwon: number | null
  priceCap: boolean | null
  presentationType: 'SALE' | 'COMPLEX_RENTAL' | 'SCATTERED_RENTAL'
  regions: string[]
  siteCount: number
  totalSupplyCount: number | null
  minDepositWon: number | null
  minMonthlyRentWon: number | null
  publishedDate: string | null
}

export interface AnnouncementOffering {
  id: number
  targetGroup: string | null
  houseType: string | null
  areaM2: number | null
  totalCount: number | null
  supplyCount: number | null
  waitlistCount: number | null
  depositMinWon: number | null
  depositMaxWon: number | null
  monthlyRentMinWon: number | null
  monthlyRentMaxWon: number | null
  termsText: string | null
}

export interface AnnouncementSite {
  id: number
  siteKind: 'COMPLEX' | 'PROPERTY'
  name: string | null
  address: string | null
  regionName: string | null
  dongName: string | null
  complexNorm: string | null
  offerings: AnnouncementOffering[]
}

export interface AnnouncementList {
  items: AnnouncementSummary[]
  page: number
  size: number
  totalCount: number
}

export interface AnnouncementDetail extends AnnouncementSummary {
  bjdCode: string | null
  contractDate: string | null
  summary: Record<string, unknown>
  collectedAt: string
  updatedAt: string
  margin: AnnouncementMargin | null
  privateMargin: PrivateMarginView | null
  sites: AnnouncementSite[]
}

export interface SourceStatusItem {
  sourceCode: string
  name: string
  grade: string
  lastSuccessAt: string | null
  displayAvailable: boolean
}

export interface DataPreview {
  anonymousIdMasked: string
  deviceCount: number
  watchRegionCount: number
  watchComplexCount: number
  interestTypeCount: number
  notificationCount: number
}

export interface RegionGroupRegion {
  bjdCode: string
  guName: string
  announcementCount: number
  transactionCount: number
}

export interface RegionGroups {
  sidos: { sidoCode: string; sidoName: string; regions: RegionGroupRegion[] }[]
}

export interface Preferences {
  anonymousId: string
  alertLevel: string
  interestTypes: string[]
  txAlertOptin: boolean
  dailyDigestEnabled: boolean
  dailyDigestTime: string | null
  dndStart: string | null
  dndEnd: string | null
  watchRegions: { guName: string; sidoName: string | null }[]
  updatedAt: string
}
