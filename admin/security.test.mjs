import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import {
  parseApiResponse,
  renderClassificationRows,
  renderComplexIdentityRows,
  renderReviewedComplexRows,
  renderPolicyRows,
  renderShadowComparableRows,
  safeHttpsUrl,
} from './app.mjs';

class FakeClassList {
  values = new Set();
  add(...values) { values.forEach((value) => this.values.add(value)); }
  toggle(value, enabled) { enabled ? this.values.add(value) : this.values.delete(value); }
}

class FakeElement {
  constructor(tagName) {
    this.tagName = tagName.toUpperCase();
    this.children = [];
    this.classList = new FakeClassList();
    this.textContent = '';
  }
  append(...children) { this.children.push(...children); }
  addEventListener() {}
  replaceChildren(...children) { this.children = children; }
}

function descendants(node) {
  return node.children.flatMap((child) => [child, ...descendants(child)]);
}

test('policy renderer keeps malicious titles as text and rejects non-HTTPS links', () => {
  globalThis.document = { createElement: (tagName) => new FakeElement(tagName) };
  const tbody = new FakeElement('tbody');
  const malicious = '<img src=x onerror=globalThis.pwned=true>';

  renderPolicyRows(tbody, [{
    id: 1,
    title: malicious,
    eventDate: '2026-07-14',
    sourceUrl: 'javascript:alert(1)',
  }]);

  const nodes = descendants(tbody);
  assert.equal(nodes.some((node) => node.tagName === 'IMG' || node.tagName === 'SCRIPT'), false);
  assert.equal(nodes.some((node) => node.textContent === malicious), true);
  assert.equal(nodes.some((node) => node.tagName === 'A'), false);
  delete globalThis.document;
});

test('only absolute HTTPS links without embedded credentials are allowed', () => {
  assert.equal(safeHttpsUrl('https://example.com/policy'), 'https://example.com/policy');
  assert.equal(safeHttpsUrl('http://example.com'), null);
  assert.equal(safeHttpsUrl('javascript:alert(1)'), null);
  assert.equal(safeHttpsUrl('https://user:pass@example.com'), null);
});

test('shadow evidence reasons are rendered only as text', () => {
  globalThis.document = { createElement: (tagName) => new FakeElement(tagName) };
  const tbody = new FakeElement('tbody');
  const malicious = '<svg onload=globalThis.pwned=true>';

  renderShadowComparableRows(tbody, [{
    transactionRevisionId: 1,
    included: false,
    reason: malicious,
    contractDate: '2026-05-01',
  }]);

  const nodes = descendants(tbody);
  assert.equal(nodes.some((node) => node.tagName === 'SVG' || node.tagName === 'SCRIPT'), false);
  assert.equal(nodes.some((node) => node.textContent === malicious), true);
  delete globalThis.document;
});

test('classification candidates render source values as text and fixed select options', () => {
  globalThis.document = { createElement: (tagName) => new FakeElement(tagName) };
  const tbody = new FakeElement('tbody');
  const malicious = '<img src=x onerror=globalThis.pwned=true>';

  renderClassificationRows(tbody, [{
    announcementId: 7,
    title: malicious,
    sourceCode: 'APPLYHOME_UNRANKED',
    guName: '강남구',
    propertyInterest: 'UNKNOWN',
    resupplyReason: 'UNKNOWN',
    occupancyState: 'UNKNOWN',
    activeUnitCount: 2,
    hasCoordinates: true,
  }], () => {});

  const nodes = descendants(tbody);
  assert.equal(nodes.some((node) => node.tagName === 'IMG' || node.tagName === 'SCRIPT'), false);
  assert.equal(nodes.some((node) => node.textContent.includes?.(malicious)), true);
  assert.equal(nodes.filter((node) => node.tagName === 'SELECT').length, 3);
  delete globalThis.document;
});

test('complex identity candidates render source names as text and lock pending rows', () => {
  globalThis.document = { createElement: (tagName) => new FakeElement(tagName) };
  const tbody = new FakeElement('tbody');
  const malicious = '<img src=x onerror=globalThis.pwned=true>';

  renderComplexIdentityRows(tbody, [
    {
      revisionId: 1,
      complexId: 'c1',
      displayName: malicious,
      guName: '강남구',
      address: '서울 강남구 테스트로 1',
      householdCount: 500,
      matchKey: 'JIBUN',
      matchValue: '역삼동 736',
      linkableTransactionCount: 137,
    },
    {
      revisionId: 2,
      complexId: 'c2',
      displayName: '처리중단지',
      guName: '송파구',
      pendingCommandStatus: 'PENDING',
    },
  ], () => {});

  const nodes = descendants(tbody);
  assert.equal(nodes.some((node) => node.tagName === 'IMG' || node.tagName === 'SCRIPT'), false);
  assert.equal(nodes.some((node) => node.textContent === malicious), true);
  // 이미 발행된 커맨드가 있는 단지는 중복 발행을 막는다.
  const buttons = nodes.filter((node) => node.tagName === 'BUTTON');
  assert.equal(buttons.length, 4);
  assert.equal(buttons.filter((node) => node.disabled === true).length, 2);
  delete globalThis.document;
});

test('reviewed complex rows surface link impact and lock rows with a pending correction', () => {
  globalThis.document = { createElement: (tagName) => new FakeElement(tagName) };
  const tbody = new FakeElement('tbody');
  const malicious = '<img src=x onerror=globalThis.pwned=true>';

  renderReviewedComplexRows(tbody, [
    {
      revisionId: 9,
      complexId: 'c9',
      displayName: malicious,
      guName: '송파구',
      identityStatus: 'VERIFIED',
      linkedTransactionCount: 420,
      reviewSource: 'REVIEW_COMMAND:12',
    },
    {
      revisionId: 10,
      complexId: 'c10',
      displayName: '정정중단지',
      identityStatus: 'VERIFIED',
      linkedTransactionCount: 3,
      pendingCommandStatus: 'PENDING',
    },
  ], () => {});

  const nodes = descendants(tbody);
  assert.equal(nodes.some((node) => node.tagName === 'IMG' || node.tagName === 'SCRIPT'), false);
  assert.equal(nodes.some((node) => node.textContent === malicious), true);
  // 철회 시 해제될 건수를 읽을 수 있어야 한다.
  assert.equal(nodes.some((node) => node.textContent === '420'), true);
  const buttons = nodes.filter((node) => node.tagName === 'BUTTON');
  assert.equal(buttons.length, 2);
  assert.equal(buttons.filter((node) => node.disabled === true).length, 1);
  delete globalThis.document;
});

test('HTML gateway errors are reported by HTTP status instead of parsed as JSON', () => {
  const response = {
    ok: false,
    status: 502,
    statusText: 'Bad Gateway',
    headers: new Headers({ 'content-type': 'text/html' }),
  };

  assert.throws(
    () => parseApiResponse(response, '<html><h1>502 Bad Gateway</h1></html>'),
    /API 요청 실패 \(502 Bad Gateway\)/,
  );
});

test('admin assets contain no inline code or innerHTML rendering', async () => {
  const index = await readFile(new URL('./index.html', import.meta.url), 'utf8');
  const app = await readFile(new URL('./app.mjs', import.meta.url), 'utf8');
  const nginx = await readFile(new URL('./nginx.conf', import.meta.url), 'utf8');

  assert.doesNotMatch(index, /<style(?:\s|>)/i);
  assert.doesNotMatch(index, /<script(?![^>]*\bsrc=)/i);
  assert.doesNotMatch(index, /\sstyle=/i);
  assert.doesNotMatch(app, /innerHTML/);
  assert.match(nginx, /Content-Security-Policy/);
  assert.doesNotMatch(nginx, /unsafe-inline/);
  assert.match(nginx, /location = \/app\.mjs[\s\S]*default_type application\/javascript/);
});
