import { describe, expect, it } from 'vitest'
import { PUSH_STATUS_TEXT, registerPush } from './firebase'

describe('push setup result', () => {
  it('reports missing provider configuration as a provider error', async () => {
    await expect(registerPush()).resolves.toEqual({ ok: false, status: 'PROVIDER_ERROR' })
  })

  it('has distinct user messages for unsupported, denied, and provider failures', () => {
    expect(PUSH_STATUS_TEXT.UNSUPPORTED).toContain('지원하지')
    expect(PUSH_STATUS_TEXT.DENIED).toContain('거부')
    expect(PUSH_STATUS_TEXT.PROVIDER_ERROR).toContain('제공자')
  })
})
