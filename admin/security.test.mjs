import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import {
  parseApiResponse,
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
