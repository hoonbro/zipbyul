const TOKEN_KEY = 'jb_internal_token';
const STATUS_CLASSES = new Set([
  'DRAFT', 'PENDING', 'RUNNING', 'SUCCESS', 'PARTIAL', 'DONE', 'FAILED',
  'COMPLETED', 'SHADOW', 'UNAVAILABLE',
]);

export function safeHttpsUrl(value) {
  if (!value) return null;
  try {
    const url = new URL(String(value));
    if (url.protocol !== 'https:' || url.username || url.password) return null;
    return url.href;
  } catch {
    return null;
  }
}

export function parseApiResponse(response, text) {
  const contentType = response.headers.get('content-type') || '';
  let data = null;

  if (text && contentType.includes('json')) {
    try {
      data = JSON.parse(text);
    } catch {
      throw new Error(`API 응답 JSON 해석 실패 (${response.status})`);
    }
  }

  if (!response.ok) {
    throw new Error(data?.error?.message || `API 요청 실패 (${response.status} ${response.statusText})`);
  }
  if (text && !contentType.includes('json')) {
    throw new Error(`API가 JSON이 아닌 응답을 반환했습니다 (${response.status})`);
  }
  return data;
}

function textCell(value, className) {
  const td = document.createElement('td');
  td.textContent = String(value ?? '—');
  if (className) td.className = className;
  return td;
}

function statusCell(status) {
  const td = document.createElement('td');
  const tag = document.createElement('span');
  tag.classList.add('tag');
  const value = String(status ?? '—');
  if (STATUS_CLASSES.has(value)) tag.classList.add(value);
  tag.textContent = value;
  td.append(tag);
  return td;
}

function row(...cells) {
  const tr = document.createElement('tr');
  tr.append(...cells);
  return tr;
}

const fmt = (value) => value ? String(value).replace('T', ' ').slice(5, 19) : '—';
const fmtNumber = (value) => value == null ? '—' : Number(value).toLocaleString('ko-KR');
const typeLabel = (value) => ({
  YOUTH_SAFE_HOUSE: '청년안심주택',
  LONG_TERM_JEONSE: '장기전세',
}[value] || value || '—');

export function renderHealthRows(tbody, rows) {
  tbody.replaceChildren(...rows.map((item) => {
    const source = textCell(item.name);
    const code = document.createElement('span');
    code.className = 'muted';
    code.textContent = ` ${item.sourceCode ?? ''}`;
    source.append(code);
    return row(
      source,
      textCell(item.grade),
      textCell(item.collectType, 'muted'),
      statusCell(item.lastStatus),
      textCell(fmt(item.lastSuccessAt)),
      textCell(fmt(item.lastPartialAt)),
      textCell(fmt(item.lastFailureAt)),
      textCell(item.lastFailureReason || '—', 'muted'),
      textCell(item.count24h),
      textCell(`${item.successRuns24h ?? 0}/${item.partialRuns24h ?? 0}/${item.failedRuns24h ?? 0}`),
      textCell(item.consecutiveFailureCount || 0),
      textCell(item.displayAvailable ? '✓' : '✗'),
    );
  }));
}

export function renderLogRows(tbody, rows) {
  tbody.replaceChildren(...rows.map((item) => row(
    textCell(item.id),
    textCell(item.sourceCode),
    statusCell(item.status),
    textCell(item.trigger, 'muted'),
    textCell(item.fetchedCount),
    textCell(item.newCount ?? item.fetchedCount),
    textCell(item.duplicateCount),
    textCell(`${item.succeededCount ?? 0}/${item.attemptedCount ?? 0}`),
    textCell(item.failedCount ?? 0),
    textCell(item.excludedCount ?? 0),
    textCell(fmt(item.startedAt), 'muted'),
    textCell(fmt(item.finishedAt), 'muted'),
    textCell(item.failureReason || '—', 'muted'),
  )));
}

export function renderJobRows(tbody, rows) {
  tbody.replaceChildren(...rows.map((item) => row(
    textCell(item.id),
    textCell(item.source),
    statusCell(item.status),
    textCell(fmt(item.requestedAt), 'muted'),
    textCell(fmt(item.startedAt), 'muted'),
    textCell(fmt(item.finishedAt), 'muted'),
    textCell(item.message || '—', 'muted'),
  )));
}

export function renderPolicyRows(tbody, rows) {
  tbody.replaceChildren(...rows.map((item) => {
    const linkCell = textCell('—', 'muted');
    const href = safeHttpsUrl(item.sourceUrl);
    if (href) {
      const link = document.createElement('a');
      link.href = href;
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      link.textContent = '링크';
      linkCell.replaceChildren(link);
    }
    return row(
      textCell(item.id),
      textCell(item.title),
      textCell(item.eventDate, 'muted'),
      linkCell,
    );
  }));
}

export function renderAnnouncementRows(tbody, rows, onPublish) {
  tbody.replaceChildren(...rows.map((item) => {
    const action = textCell('—');
    if (item.status === 'DRAFT') {
      const button = document.createElement('button');
      button.className = 'tiny secondary';
      button.type = 'button';
      button.textContent = '발행';
      button.addEventListener('click', () => onPublish(item.id));
      action.replaceChildren(button);
    }
    return row(
      textCell(item.id),
      statusCell(item.status),
      textCell(item.title || '(제목 없음)'),
      textCell(typeLabel(item.supplyType), 'muted'),
      textCell(item.guName || '—', 'muted'),
      textCell(item.announcementId, 'muted'),
      textCell(item.message || '—', 'muted'),
      textCell(fmt(item.requestedAt), 'muted'),
      action,
    );
  }));
}

export function renderShadowPublicationRows(tbody, rows, onSelect) {
  tbody.replaceChildren(...rows.map((item) => {
    const action = textCell('—');
    const button = document.createElement('button');
    button.className = 'tiny secondary';
    button.type = 'button';
    button.textContent = '근거 보기';
    button.addEventListener('click', () => onSelect(item.publicationId));
    action.replaceChildren(button);
    return row(
      textCell(item.publicationId),
      textCell(item.announcementId),
      textCell(item.announcementTitle || '(제목 없음)'),
      textCell(item.calculationDate, 'muted'),
      statusCell(item.status),
      textCell(`${item.completedPrimaryUnitCount}/${item.expectedPrimaryUnitCount}`),
      textCell(item.unavailableCount),
      textCell(fmt(item.publishedAt), 'muted'),
      action,
    );
  }));
}

export function renderShadowSnapshotRows(tbody, rows, onEvidence) {
  tbody.replaceChildren(...rows.map((item) => {
    const action = textCell('—');
    const button = document.createElement('button');
    button.className = 'tiny ghost';
    button.type = 'button';
    button.textContent = '거래 근거';
    button.addEventListener('click', () => onEvidence(item.snapshotId));
    action.replaceChildren(button);
    return row(
      textCell(item.snapshotId),
      textCell(item.houseType || item.announcementUnitId),
      textCell(item.areaM2 == null ? '—' : `${fmtNumber(item.areaM2)}㎡`),
      textCell(item.candidatePolicyId || '—', 'muted'),
      statusCell(item.capturedModelStatus || '—'),
      statusCell(item.priceVerdict || '—'),
      textCell(item.unavailableReason || '—', 'muted'),
      textCell(fmtNumber(item.pointEstimateManwon)),
      textCell(`${item.transactionCount}/${item.distinctComplexCount}`),
      textCell(item.indexReferenceMonth || '—', 'muted'),
      action,
    );
  }));
}

export function renderShadowComparableRows(tbody, rows) {
  tbody.replaceChildren(...rows.map((item) => row(
    textCell(item.transactionRevisionId),
    textCell(item.included ? '사용' : '제외', item.included ? 'included' : 'excluded'),
    textCell(item.reason, 'muted'),
    textCell(item.contractDate),
    textCell(item.areaM2 == null ? '—' : `${fmtNumber(item.areaM2)}㎡`),
    textCell(fmtNumber(item.rawPriceManwon)),
    textCell(fmtNumber(item.timeAdjustedPrice)),
    textCell(fmtNumber(item.candidateValue)),
    textCell(item.distanceM == null ? '—' : `${fmtNumber(Math.round(Number(item.distanceM)))}m`),
    textCell(item.dealingType || '—', 'muted'),
  )));
}

export function renderCrosswalkRows(tbody, rows, onReview) {
  tbody.replaceChildren(...rows.map((item) => {
    const decide = (decision) => {
      const button = document.createElement('button');
      button.className = decision === 'VERIFIED' ? 'primary' : 'ghost';
      button.textContent = decision === 'VERIFIED' ? '승인' : '반려';
      button.addEventListener('click', () => onReview(item, decision));
      return button;
    };
    const actions = document.createElement('td');
    actions.append(decide('VERIFIED'), decide('REJECTED'));
    return row(
      textCell(item.projectLabel || '(제목 없음)'),
      textCell(item.projectAddress, 'muted'),
      textCell(item.complexAddress, 'muted'),
      textCell(item.distanceMeters == null ? '—' : `${fmtNumber(item.distanceMeters)}m`),
      textCell(item.approvalDate),
      textCell(fmtNumber(item.householdCount)),
      textCell(item.plannedMoveInYm),
      actions,
    );
  }));
}

export function renderComplexIdentityRows(tbody, rows, onReview) {
  tbody.replaceChildren(...rows.map((item) => {
    const decide = (decision) => {
      const button = document.createElement('button');
      button.className = decision === 'VERIFIED' ? 'primary' : 'ghost';
      button.textContent = decision === 'VERIFIED' ? '승인' : '반려';
      button.disabled = Boolean(item.pendingCommandStatus);
      button.addEventListener('click', () => onReview(item, decision));
      return button;
    };
    const actions = document.createElement('td');
    if (item.pendingCommandStatus) {
      const pending = document.createElement('span');
      pending.className = 'muted';
      pending.textContent = `처리 중 (${item.pendingCommandStatus}) `;
      actions.append(pending);
    }
    actions.append(decide('VERIFIED'), decide('REJECTED'));
    return row(
      textCell(item.displayName || '(이름 없음)'),
      textCell(item.guName, 'muted'),
      textCell(item.address, 'muted'),
      textCell(item.approvalDate),
      textCell(fmtNumber(item.householdCount)),
      textCell(
        item.matchKey === 'JIBUN' ? `지번 ${item.matchValue}` : `이름 ${item.matchValue}`,
        item.matchKey === 'JIBUN' ? undefined : 'muted',
      ),
      textCell(fmtNumber(item.linkableTransactionCount)),
      textCell(item.lastContractDate),
      actions,
    );
  }));
}

export function renderReviewedComplexRows(tbody, rows, onRevoke) {
  tbody.replaceChildren(...rows.map((item) => {
    const actions = document.createElement('td');
    if (item.pendingCommandStatus) {
      const pending = document.createElement('span');
      pending.className = 'muted';
      pending.textContent = `처리 중 (${item.pendingCommandStatus}) `;
      actions.append(pending);
    }
    const button = document.createElement('button');
    button.className = 'ghost';
    button.textContent = '승인 철회';
    button.disabled = Boolean(item.pendingCommandStatus);
    button.addEventListener('click', () => onRevoke(item));
    actions.append(button);
    return row(
      textCell(item.displayName || '(이름 없음)'),
      textCell(item.guName, 'muted'),
      textCell(item.address, 'muted'),
      textCell(item.identityStatus),
      textCell(fmtNumber(item.linkedTransactionCount)),
      textCell(item.reviewSource, 'muted'),
      actions,
    );
  }));
}

const CLASSIFICATION_OPTIONS = {
  propertyInterest: [
    ['COMPLETED_OWNERSHIP', '완료주택 소유권'],
    ['PRESALE_RIGHT', '분양권'],
    ['OCCUPANCY_RIGHT', '입주권'],
    ['UNKNOWN', '미확정'],
  ],
  resupplyReason: [
    ['INITIAL_SUPPLY', '최초공급'],
    ['REMAINDER', '잔여세대'],
    ['CONTRACT_CANCELLATION', '계약취소'],
    ['ILLEGAL_ACT_REISSUE', '불법행위 재공급'],
    ['OPTIONAL_SUPPLY', '임의공급'],
    ['UNKNOWN', '미확정'],
  ],
  occupancyState: [
    ['POST_OCCUPANCY', '입주 후'],
    ['PRE_OCCUPANCY', '입주 전'],
    ['UNKNOWN', '미확정'],
  ],
};

function classificationSelect(options, current) {
  const select = document.createElement('select');
  options.forEach(([value, label]) => {
    const option = document.createElement('option');
    option.value = value;
    option.textContent = label;
    option.selected = value === current;
    select.append(option);
  });
  return select;
}

export function renderClassificationRows(tbody, rows, onReview) {
  tbody.replaceChildren(...rows.map((item) => {
    const interest = classificationSelect(
      CLASSIFICATION_OPTIONS.propertyInterest,
      item.propertyInterest,
    );
    const resupply = classificationSelect(
      CLASSIFICATION_OPTIONS.resupplyReason,
      item.resupplyReason,
    );
    const occupancy = classificationSelect(
      CLASSIFICATION_OPTIONS.occupancyState,
      item.occupancyState,
    );
    const action = document.createElement('td');
    const status = document.createElement('span');
    status.className = 'muted';
    status.textContent = item.pendingCommandStatus || '검토 대기';
    const button = document.createElement('button');
    button.className = 'tiny secondary';
    button.type = 'button';
    button.textContent = '분류 저장';
    button.disabled = Boolean(item.pendingCommandStatus);
    button.addEventListener('click', () => onReview(item, {
      propertyInterest: interest.value,
      resupplyReason: resupply.value,
      occupancyState: occupancy.value,
    }));
    action.append(status, button);

    const interestCell = document.createElement('td');
    interestCell.append(interest);
    const resupplyCell = document.createElement('td');
    resupplyCell.append(resupply);
    const occupancyCell = document.createElement('td');
    occupancyCell.append(occupancy);
    return row(
      textCell(`#${item.announcementId} ${item.title || '(제목 없음)'}`),
      textCell(`${item.sourceCode || '—'} / ${item.guName || '—'}`, 'muted'),
      textCell(`${item.projectAddress || '—'} / ${item.complexAddress || '—'}`, 'muted'),
      textCell(`${item.plannedMoveInYm || '—'} / ${item.approvalDate || '—'}`),
      textCell(
        `${fmtNumber(item.householdCount)}세대 / ${item.hasCoordinates ? '좌표✓' : '좌표✗'} / `
        + `${item.activeUnitCount}형`,
      ),
      interestCell,
      resupplyCell,
      occupancyCell,
      action,
    );
  }));
}

function initialize() {
  const $ = (selector) => document.querySelector(selector);
  const message = $('#msg');
  const workerMeta = $('#workerMeta');
  const getToken = () => sessionStorage.getItem(TOKEN_KEY) || '';

  function note(text, ok = false) {
    message.textContent = text;
    message.classList.toggle('ok', ok);
  }

  async function api(path, options = {}) {
    const token = getToken();
    if (!token) {
      note('토큰을 먼저 입력하세요.');
      throw new Error('no token');
    }
    const response = await fetch(path, {
      method: options.method || 'GET',
      headers: {
        'X-Internal-Token': token,
        ...(options.body ? { 'Content-Type': 'application/json' } : {}),
      },
      body: options.body ? JSON.stringify(options.body) : undefined,
    });
    const text = await response.text();
    return parseApiResponse(response, text);
  }

  async function loadHealth() {
    try {
      renderHealthRows($('#health tbody'), await api('/internal/source-health'));
      note('연결됨', true);
    } catch (error) {
      note('소스 헬스 로드 실패: ' + error.message);
    }
  }

  async function loadLogs() {
    try {
      const rows = await api('/internal/admin/collect/logs?limit=30');
      renderLogRows($('#logs tbody'), rows);
      const latest = rows[0];
      workerMeta.textContent = latest
        ? `마지막 워커 실행 ${fmt(latest.startedAt)} · 처리 ${latest.fetchedCount ?? 0}건 · 신규 ${latest.newCount ?? latest.fetchedCount ?? 0}건`
        : '마지막 워커 실행 —';
    } catch {
      // 토큰 없거나 일시 오류는 health 메시지로 표시한다.
    }
  }

  async function loadJobs() {
    try {
      renderJobRows($('#jobs tbody'), await api('/internal/admin/collect/jobs?limit=20'));
    } catch {
      // 토큰 없거나 일시 오류는 health 메시지로 표시한다.
    }
  }

  async function loadPolicy() {
    try {
      renderPolicyRows($('#policy tbody'), await api('/internal/admin/policy?limit=20'));
    } catch {
      // 토큰 없거나 일시 오류는 health 메시지로 표시한다.
    }
  }

  async function loadShadowPublications() {
    try {
      const rows = await api('/internal/margin/shadow?limit=50');
      renderShadowPublicationRows($('#marginPublications tbody'), rows, loadShadowDetail);
      $('#marginMeta').textContent = rows.length
        ? `현재 publication ${rows.length}건 · 모두 내부 SHADOW`
        : '현재 계산 대상 없음';
    } catch (error) {
      note('SHADOW 결과 로드 실패: ' + error.message);
    }
  }

  async function loadCrosswalkCandidates() {
    try {
      const rows = await api('/internal/margin/crosswalk/candidates?limit=50');
      renderCrosswalkRows($('#crosswalkCandidates tbody'), rows, reviewCrosswalk);
      $('#crosswalkMeta').textContent = rows.length
        ? `검증 대기 ${rows.length}건 · DATA-03`
        : '검증 대기 없음';
    } catch (error) {
      note('crosswalk 후보 로드 실패: ' + error.message);
    }
  }

  async function loadComplexIdentityCandidates() {
    try {
      const rows = await api('/internal/margin/complex-identity/candidates?limit=100');
      renderComplexIdentityRows(
        $('#complexIdentityCandidates tbody'),
        rows,
        reviewComplexIdentity,
      );
      const pending = rows.filter((item) => item.pendingCommandStatus).length;
      $('#complexIdentityMeta').textContent = rows.length
        ? `검증 대기 ${rows.length}건 · 처리 중 ${pending}건`
        : '검증 대기 없음';
    } catch (error) {
      note('단지 신원 후보 로드 실패: ' + error.message);
    }
  }

  async function reviewComplexIdentity(item, decision) {
    const label = decision === 'VERIFIED' ? '승인' : '반려';
    const reason = window.prompt(
      `${label} 근거를 입력하세요 (예: 주소·사용승인 ${item.approvalDate ?? ''}·세대수 대조 완료)`,
    );
    if (reason == null || !reason.trim()) {
      note('검토 근거가 필요합니다.');
      return;
    }
    try {
      const result = await api('/internal/margin/complex-identity/review', {
        method: 'POST',
        body: {
          complexId: item.complexId,
          expectedRevisionId: item.revisionId,
          decision,
          reason: reason.trim(),
          reviewer: $('#complexIdentityReviewer').value.trim() || undefined,
        },
      });
      note(
        `단지 신원 ${label} 커맨드 #${result.commandId} (${result.status}) — collector가 곧 적용`,
        true,
      );
      await loadComplexIdentityCandidates();
    } catch (error) {
      note(`단지 신원 ${label} 실패: ` + error.message);
    }
  }

  async function loadReviewedComplexes() {
    try {
      const rows = await api('/internal/margin/complex-identity/reviewed?limit=100');
      renderReviewedComplexRows($('#reviewedComplexes tbody'), rows, revokeComplexIdentity);
      const linked = rows.reduce((sum, item) => sum + (item.linkedTransactionCount || 0), 0);
      $('#reviewedComplexMeta').textContent = rows.length
        ? `결정 완료 ${rows.length}건 · 연결된 실거래 ${linked.toLocaleString('ko-KR')}건`
        : '결정된 단지 없음';
    } catch (error) {
      note('단지 결정 이력 로드 실패: ' + error.message);
    }
  }

  async function revokeComplexIdentity(item) {
    const linked = (item.linkedTransactionCount || 0).toLocaleString('ko-KR');
    const reason = window.prompt(
      `승인을 철회하면 이 단지에 연결된 실거래 ${linked}건이 해제됩니다. 정정 근거를 입력하세요.`,
    );
    if (reason == null || !reason.trim()) {
      note('정정 근거가 필요합니다.');
      return;
    }
    try {
      const result = await api('/internal/margin/complex-identity/review', {
        method: 'POST',
        body: {
          complexId: item.complexId,
          expectedRevisionId: item.revisionId,
          decision: 'UNVERIFIED',
          reason: reason.trim(),
          reviewer: $('#complexIdentityReviewer').value.trim() || undefined,
        },
      });
      note(
        `단지 신원 철회 커맨드 #${result.commandId} (${result.status}) — collector가 연결도 해제`,
        true,
      );
      await loadReviewedComplexes();
    } catch (error) {
      note('단지 신원 철회 실패: ' + error.message);
    }
  }

  async function loadClassificationCandidates() {
    try {
      const rows = await api('/internal/margin/classifications/candidates?limit=100');
      renderClassificationRows(
        $('#classificationCandidates tbody'),
        rows,
        reviewClassification,
      );
      const pending = rows.filter((item) => item.pendingCommandStatus).length;
      $('#classificationMeta').textContent = rows.length
        ? `검토 필요 ${rows.length}건 · 처리 중 ${pending}건`
        : '검토 대기 없음';
    } catch (error) {
      note('공고 분류 후보 로드 실패: ' + error.message);
    }
  }

  async function reviewClassification(item, classification) {
    const reason = window.prompt(
      `공고 #${item.announcementId} 분류 근거를 입력하세요 (공고 원문·입주 상태·사용승인일 등)`,
    );
    if (reason == null || !reason.trim()) {
      note('분류 검토 근거가 필요합니다.');
      return;
    }
    try {
      const result = await api('/internal/margin/classifications/review', {
        method: 'POST',
        body: {
          announcementId: item.announcementId,
          expectedRevisionId: item.classificationRevisionId,
          ...classification,
          reason: reason.trim(),
          reviewer: $('#classificationReviewer').value.trim() || undefined,
        },
      });
      note(`공고 #${item.announcementId} 분류 command #${result.commandId} (${result.status})`, true);
      await loadClassificationCandidates();
    } catch (error) {
      note('공고 분류 저장 실패: ' + error.message);
    }
  }

  async function reviewCrosswalk(item, decision) {
    const label = decision === 'VERIFIED' ? '승인' : '반려';
    const reason = window.prompt(`${label} 근거를 입력하세요 (예: 주소·좌표 일치, 사용승인 ${item.approvalDate ?? ''})`);
    if (reason == null || !reason.trim()) {
      note('검토 근거가 필요합니다.');
      return;
    }
    try {
      const result = await api('/internal/margin/crosswalk/review', {
        method: 'POST',
        body: {
          projectId: item.projectId,
          complexId: item.complexId,
          expectedRevisionId: item.revisionId,
          decision,
          reason: reason.trim(),
          reviewer: $('#crosswalkReviewer').value.trim() || undefined,
        },
      });
      note(`crosswalk ${label} 커맨드 #${result.commandId} (${result.status}) — collector가 곧 적용`, true);
      await loadCrosswalkCandidates();
    } catch (error) {
      note(`crosswalk ${label} 실패: ` + error.message);
    }
  }

  async function loadShadowDetail(publicationId) {
    try {
      const detail = await api(`/internal/margin/shadow/${encodeURIComponent(publicationId)}`);
      const publication = detail.publication;
      $('#marginDetailMeta').textContent =
        `publication #${publication.publicationId} · 공고 #${publication.announcementId} · ` +
        `${publication.formulaVersion} / ${publication.configVersion}`;
      renderShadowSnapshotRows($('#marginSnapshots tbody'), detail.snapshots, loadShadowComparables);
      $('#marginComparables tbody').replaceChildren();
    } catch (error) {
      note('SHADOW 상세 로드 실패: ' + error.message);
    }
  }

  async function loadShadowComparables(snapshotId) {
    try {
      const rows = await api(
        `/internal/margin/shadow/snapshots/${encodeURIComponent(snapshotId)}/comparables?limit=200`,
      );
      $('#marginEvidenceMeta').textContent =
        `snapshot #${snapshotId} · 사용 ${rows.filter((item) => item.included).length}건 · ` +
        `제외 ${rows.filter((item) => !item.included).length}건`;
      renderShadowComparableRows($('#marginComparables tbody'), rows);
    } catch (error) {
      note('비교거래 근거 로드 실패: ' + error.message);
    }
  }

  async function publishAnnouncement(id) {
    try {
      const item = await api(`/internal/admin/announcement/${encodeURIComponent(id)}/publish`, {
        method: 'POST',
      });
      note(`임시저장 #${item.id} 발행 대기열 등록`, true);
      await loadAnnouncementQueue();
    } catch (error) {
      note('임시저장 발행 실패: ' + error.message);
    }
  }

  async function loadAnnouncementQueue() {
    try {
      const rows = await api('/internal/admin/announcement?limit=20');
      renderAnnouncementRows($('#annq tbody'), rows, publishAnnouncement);
    } catch {
      // 토큰 없거나 일시 오류는 health 메시지로 표시한다.
    }
  }

  function announcementPayload() {
    return {
      title: $('#aTitle').value.trim() || null,
      supplyType: $('#aType').value,
      guName: $('#aGu').value.trim() || null,
      dongName: $('#aDong').value.trim() || null,
      applyStart: $('#aStart').value || null,
      applyEnd: $('#aEnd').value || null,
      winnerDate: $('#aWinner').value || null,
      contractDate: $('#aContract').value || null,
      sourceUrl: $('#aUrl').value.trim() || null,
    };
  }

  function clearAnnouncementForm() {
    ['#aTitle', '#aGu', '#aDong', '#aUrl', '#aStart', '#aEnd', '#aWinner', '#aContract']
      .forEach((selector) => { $(selector).value = ''; });
  }

  async function submitAnnouncement(draft) {
    const title = $('#aTitle').value.trim();
    const guName = $('#aGu').value.trim();
    if (!draft && (!title || !guName)) {
      note('발행하려면 제목과 자치구를 입력하세요.');
      return;
    }
    try {
      const item = await api(`/internal/admin/announcement${draft ? '?draft=true' : ''}`, {
        method: 'POST',
        body: announcementPayload(),
      });
      note(draft ? `임시저장 #${item.id} 저장됨` : `공고 큐 #${item.id} 등록됨 (수집기 처리 대기)`, true);
      clearAnnouncementForm();
      await loadAnnouncementQueue();
    } catch (error) {
      note((draft ? '임시저장' : '공고 큐 등록') + ' 실패: ' + error.message);
    }
  }

  $('#token').value = getToken();
  $('#addPolicy').addEventListener('click', async () => {
    const title = $('#pTitle').value.trim();
    const eventDate = $('#pDate').value;
    if (!title || !eventDate) {
      note('제목과 날짜를 입력하세요.');
      return;
    }
    try {
      const item = await api('/internal/admin/policy', {
        method: 'POST',
        body: { title, eventDate, sourceUrl: $('#pUrl').value.trim() || null },
      });
      note(`정책 일정 #${item.id} 등록됨`, true);
      $('#pTitle').value = '';
      $('#pUrl').value = '';
      await loadPolicy();
    } catch (error) {
      note('정책 일정 등록 실패: ' + error.message);
    }
  });
  $('#saveDraft').addEventListener('click', () => submitAnnouncement(true));
  $('#addAnn').addEventListener('click', () => submitAnnouncement(false));
  $('#saveToken').addEventListener('click', () => {
    sessionStorage.setItem(TOKEN_KEY, $('#token').value.trim());
    note('토큰 저장됨', true);
    loadHealth(); loadJobs(); loadLogs(); loadPolicy(); loadAnnouncementQueue();
    loadShadowPublications(); loadCrosswalkCandidates(); loadClassificationCandidates();
    loadComplexIdentityCandidates(); loadReviewedComplexes();
  });
  $('#refreshHealth').addEventListener('click', () => { loadHealth(); loadLogs(); });
  $('#refreshMargin').addEventListener('click', loadShadowPublications);
  $('#refreshCrosswalk').addEventListener('click', loadCrosswalkCandidates);
  $('#refreshClassification').addEventListener('click', loadClassificationCandidates);
  $('#refreshComplexIdentity').addEventListener('click', loadComplexIdentityCandidates);
  $('#refreshReviewedComplex').addEventListener('click', loadReviewedComplexes);
  document.querySelectorAll('.run-collect').forEach((button) => {
    button.addEventListener('click', async () => {
      try {
        const job = await api('/internal/admin/collect', {
          method: 'POST',
          body: { source: button.dataset.source },
        });
        note(`수집 잡 #${job.id} (${job.source}) 큐잉됨`, true);
        await loadJobs();
      } catch (error) {
        note('수집 큐잉 실패: ' + error.message);
      }
    });
  });
  $('#runNotif').addEventListener('click', async () => {
    try {
      const result = await api('/internal/notifications/run-once', { method: 'POST' });
      note(`알림 워커 실행됨 · processed=${result.processed}`, true);
    } catch (error) {
      note('알림 워커 실행 실패: ' + error.message);
    }
  });
  $('#runReplay').addEventListener('click', async () => {
    const type = $('#replayType').value;
    const id = $('#replayId').value.trim();
    const reason = $('#replayReason').value.trim();
    if (!/^\d+$/.test(id) || !reason) {
      note('재처리 대상 ID와 사유를 입력하세요.');
      return;
    }
    try {
      const result = await api(`/internal/notifications/${type}/${encodeURIComponent(id)}/replay`, {
        method: 'POST',
        body: { reason },
      });
      note(result.accepted
        ? `${result.targetType} #${result.targetId} 재처리 등록됨`
        : `재처리 거부: ${result.detail}`, result.accepted);
    } catch (error) {
      note('재처리 실패: ' + error.message);
    }
  });

  if (getToken()) {
    loadHealth(); loadJobs(); loadLogs(); loadPolicy(); loadAnnouncementQueue();
    loadShadowPublications(); loadCrosswalkCandidates(); loadClassificationCandidates();
    loadComplexIdentityCandidates(); loadReviewedComplexes();
  }
  setInterval(() => { loadJobs(); loadLogs(); loadAnnouncementQueue(); }, 3000);
}

if (typeof document !== 'undefined') initialize();
