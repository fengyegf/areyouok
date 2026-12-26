/**
 * DSH 0.2.2-rc.2 removed `connection.authenticatedUrl`; the Token provider now
 * contributes its signed login entry through the `webserver/entry-url` event.
 * The gateway must collect that entry (with the WebServer as the event's this)
 * and redeem it for the loopback auth cookie, without the old Connection API.
 *
 * @module dsh-gateway/test/auth-entry.test
 */

import assert from 'node:assert/strict'
import { after, before, describe, it } from 'node:test'

import {
  createResources,
  libStatus,
  makeCtx,
  makeLogger,
  startGateway,
  waitForDsh,
  waitForHealth,
} from './helper.mjs'
import { MockDsh } from './mock-dsh.mjs'

const REQUIRED = ['index.js', 'dsh.js', 'hub.js', 'http.js', 'ws.js']
const status = await libStatus()
const missing = REQUIRED.filter((name) => status.missing.includes(name))
const reason = missing.length === 0 ? undefined : `lib modules not implemented yet: ${missing.join(', ')}`

describe('DSH 0.3 entry-url authentication', { skip: reason }, () => {
  /** @type {ReturnType<typeof createResources>} */
  let resources
  /** @type {MockDsh} */
  let mock
  /** @type {any} */
  let gateway
  /** @type {string|null} */
  let seenBaseUrl = null

  before(async () => {
    resources = createResources()
    mock = new MockDsh()
    await mock.start()
    resources.add(() => mock.stop())

    const ctx = makeCtx({
      origin: mock.origin,
      port: mock.port,
      host: mock.host,
      launchToken: mock.launchToken,
      logger: makeLogger(),
    })
    // New host: Connection has no authenticatedUrl. Only the Token provider's
    // entry-url listener can produce the signed login URL.
    delete ctx.connection.authenticatedUrl
    ctx.on('webserver/entry-url', (baseUrl, entries) => {
      seenBaseUrl = baseUrl
      const url = new URL(baseUrl)
      url.searchParams.set('token', mock.launchToken)
      entries.push({ label: 'dsh web', url: url.href, open: true })
    })

    const started = await startGateway({ mock, resources, ctx, config: { ringSize: 16 } })
    gateway = started.gateway
    await waitForHealth(started.lanBase)
  })

  after(async () => {
    await resources.disposeAll()
  })

  it('connects the loopback mux through the contributed signed entry URL', async () => {
    await waitForDsh(gateway, { timeoutMs: 20_000 })
    assert.equal(seenBaseUrl, mock.origin)
    assert.equal(gateway.dsh.connected, true)
    assert.equal(gateway.hub.getDshStatus().connected, true)
    // The cookie was actually redeemed (the mock only opens the mux after it),
    // and it is kept in memory, not persisted into the state file.
    assert.ok(gateway.dsh._cookie?.startsWith('dsh-auth-'))
  })
})
