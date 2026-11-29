/**
 * `/v1/sessions/{id}/goal` end-to-end: the real HTTP listener + gateway stack
 * against the mock DSH.
 *
 * The endpoint is a thin read-then-write over DSH `goals/*`: it always fetches
 * the current `{id, revision}` first, then mutates with that ref. These tests
 * pin the contract the APK depends on: the echoed GoalView (or `null` after
 * `clear`), the strict flat RPC args, and the 400/409/502 error codes.
 *
 * @module dsh-gateway/test/goal.test
 */

import assert from 'node:assert/strict'
import { after, before, beforeEach, describe, it } from 'node:test'

import {
  createResources,
  libStatus,
  request,
  startGateway,
  waitForDsh,
  waitForHealth,
} from './helper.mjs'
import { MockDsh } from './mock-dsh.mjs'

const REQUIRED = ['index.js', 'hub.js', 'dsh.js', 'http.js']
const status = await libStatus()
const missing = REQUIRED.filter((name) => status.missing.includes(name))
const reason = missing.length === 0 ? undefined : `lib modules not implemented yet: ${missing.join(', ')}`

/** A real-shaped GoalView (`docs/goal-card.md` §2). */
const GOAL = {
  id: 'goal-1',
  revision: 1,
  objective: '重构 /recommend：把召回与排序拆开',
  phase: 'active',
  maxGoalRounds: 12,
  roundsStarted: 0,
  createdAt: 1_700_000_000_000,
  updatedAt: 1_700_000_000_000,
  activation: 'armed',
}

describe('/v1 session goal actions', { skip: reason }, () => {
  /** @type {ReturnType<typeof createResources>} */
  let resources
  /** @type {MockDsh} */
  let mock
  /** @type {any} */
  let gateway
  /** @type {string} */
  let base

  before(async () => {
    resources = createResources()
    mock = new MockDsh()
    await mock.start()
    resources.add(() => mock.stop())
    const started = await startGateway({ mock, resources, config: { ringSize: 16 } })
    gateway = started.gateway
    base = started.lanBase
    await waitForHealth(base)
    await waitForDsh(gateway)
  })

  after(async () => {
    await resources.disposeAll()
  })

  beforeEach(() => {
    mock.reset()
    // Programmed results/failures are sticky by design; this file owns the
    // mock instance, so isolate each test explicitly.
    mock.results.clear()
    mock.failures.clear()
  })

  /**
   * Call one goal action.
   * @param {string} sessionId
   * @param {unknown} [body]
   */
  const goalAction = (sessionId, body) => request(base, `/v1/sessions/${sessionId}/goal`, {
    method: 'POST',
    body,
  })

  it('edits a goal with the current ref and echoes the host GoalView', async () => {
    const edited = { ...GOAL, revision: 2, objective: '把召回与排序拆开' }
    mock.setResult('goals/get', GOAL)
    mock.setResult('goals/edit', edited)
    const response = await goalAction('s-alpha', { action: 'edit', objective: '  把召回与排序拆开  ' })
    assert.equal(response.status, 200)
    assert.deepEqual(response.json, { ok: true, sessionId: 's-alpha', goal: edited })
    // Read-then-write: the ref must come from goals/get, never from the client.
    const getCall = mock.callsFor('goals/get')
    const editCall = mock.callsFor('goals/edit')
    assert.equal(getCall.length, 1)
    assert.equal(editCall.length, 1)
    assert.ok(mock.calls.indexOf(getCall[0]) < mock.calls.indexOf(editCall[0]))
    assert.deepEqual(mock.lastCall('goals/get').args, { agentId: 's-alpha' })
    // Strict DSH codec: flat wire args, objective is trimmed before it reaches DSH.
    assert.deepEqual(mock.lastCall('goals/edit').args, {
      agentId: 's-alpha',
      ref: { id: 'goal-1', revision: 1 },
      request: { objective: '把召回与排序拆开' },
    })
  })

  it('pauses a goal and decodes the path segment', async () => {
    const paused = { ...GOAL, revision: 2, phase: 'paused' }
    mock.setResult('goals/get', GOAL)
    mock.setResult('goals/pause', paused)
    const response = await goalAction('s%2Dalpha', { action: 'pause' })
    assert.equal(response.status, 200)
    assert.deepEqual(response.json, { ok: true, sessionId: 's-alpha', goal: paused })
    assert.deepEqual(mock.lastCall('goals/pause').args, {
      agentId: 's-alpha',
      ref: { id: 'goal-1', revision: 1 },
    })
  })

  it('resumes a goal and ignores a stray objective', async () => {
    const resumed = { ...GOAL, revision: 3, phase: 'active' }
    mock.setResult('goals/get', GOAL)
    mock.setResult('goals/resume', resumed)
    const response = await goalAction('s-alpha', { action: 'resume', objective: 'ignored' })
    assert.equal(response.status, 200)
    assert.deepEqual(response.json, { ok: true, sessionId: 's-alpha', goal: resumed })
    assert.deepEqual(mock.lastCall('goals/resume').args, {
      agentId: 's-alpha',
      ref: { id: 'goal-1', revision: 1 },
    })
  })

  it('clears a goal and answers goal:null even though DSH returns a tombstone', async () => {
    mock.setResult('goals/get', GOAL)
    mock.setResult('goals/clear', { id: 'goal-1', revision: 2 })
    const response = await goalAction('s-alpha', { action: 'clear' })
    assert.equal(response.status, 200)
    assert.deepEqual(response.json, { ok: true, sessionId: 's-alpha', goal: null })
    assert.deepEqual(mock.lastCall('goals/clear').args, {
      agentId: 's-alpha',
      ref: { id: 'goal-1', revision: 1 },
    })
  })

  it('rejects a missing or unknown action with 400 invalid_request', async () => {
    for (const body of [{}, { action: 'stop' }, { action: null }, { action: 1 }, { action: ['edit'] }]) {
      const response = await goalAction('s-alpha', body)
      assert.equal(response.status, 400, `body ${JSON.stringify(body)} should be rejected`)
      assert.equal(response.json.ok, false)
      assert.equal(response.json.error.code, 'invalid_request')
      assert.match(response.json.error.message, /action/)
    }
    // An absent body reads as `{}` (readJsonBody) and is refused the same way.
    const noBody = await goalAction('s-alpha')
    assert.equal(noBody.status, 400)
    assert.equal(noBody.json.error.code, 'invalid_request')
    // Validated before DSH runs: nothing reaches the host on a bad body.
    assert.equal(mock.callsFor('goals/get').length, 0)
  })

  it('rejects an edit without a usable objective with 400 invalid_request', async () => {
    for (const objective of [undefined, null, '', '   ', 42, ['x']]) {
      const response = await goalAction('s-alpha', { action: 'edit', objective })
      assert.equal(response.status, 400, `objective ${JSON.stringify(objective)} should be rejected`)
      assert.equal(response.json.ok, false)
      assert.equal(response.json.error.code, 'invalid_request')
      assert.match(response.json.error.message, /objective/)
    }
    // The body is refused before the current goal is even read.
    assert.equal(mock.callsFor('goals/get').length, 0)
  })

  it('answers 409 no_goal when the session has no current goal', async () => {
    // Default mock answer: `goals/get` resolves to undefined (projection goal:null).
    for (const action of ['edit', 'pause', 'resume', 'clear']) {
      const body = action === 'edit' ? { action, objective: 'x' } : { action }
      const response = await goalAction('s-alpha', body)
      assert.equal(response.status, 409, `${action} should need an existing goal`)
      assert.deepEqual(response.json, {
        ok: false,
        error: { code: 'no_goal', message: 'no current goal to mutate' },
      })
    }
    // A programmed `null` reads the same as an absent goal.
    mock.setResult('goals/get', null)
    const nullGoal = await goalAction('s-alpha', { action: 'pause' })
    assert.equal(nullGoal.status, 409)
    assert.equal(nullGoal.json.error.code, 'no_goal')
    assert.equal(mock.callsFor('goals/pause').length, 0)
  })

  it('maps a DSH semantic rejection to 400 goal_rejected with the host message', async () => {
    mock.setResult('goals/get', { ...GOAL, phase: 'complete' })
    mock.failMethod('goals/resume', { code: 'goal/not-resumable', message: 'the goal is already complete' })
    const response = await goalAction('s-alpha', { action: 'resume' })
    assert.equal(response.status, 400)
    assert.deepEqual(response.json, {
      ok: false,
      error: { code: 'goal_rejected', message: 'the goal is already complete' },
    })
    assert.equal(mock.callsFor('goals/resume').length, 1)
  })

  it('answers 502 dsh_unavailable for transport failures', async () => {
    mock.setResult('goals/get', GOAL)
    for (const code of ['transport_error', 'timeout', 'aborted']) {
      mock.failMethod('goals/pause', { code, message: `${code} from the host` })
      const response = await goalAction('s-alpha', { action: 'pause' })
      assert.equal(response.status, 502, `${code} should be a link failure`)
      assert.deepEqual(response.json, {
        ok: false,
        error: { code: 'dsh_unavailable', message: 'the DSH goal service is unavailable' },
      })
    }
    assert.equal(mock.callsFor('goals/pause').length, 3)
  })

  it('answers 502 dsh_unavailable when the host has no goals endpoints', async () => {
    // An older host 404s the unclaimed /api/goals/get endpoint; dsh.js
    // surfaces that as `not_found` + `HTTP 404`, which is a link problem (retry
    // after upgrading DSH), not a rejected goal change.
    mock.failMethod('goals/get', { code: 'not_found', message: 'HTTP 404' })
    const response = await goalAction('s-alpha', { action: 'edit', objective: 'x' })
    assert.equal(response.status, 502)
    assert.deepEqual(response.json, {
      ok: false,
      error: { code: 'dsh_unavailable', message: 'the DSH goal service is unavailable' },
    })
    assert.equal(mock.callsFor('goals/edit').length, 0)
  })
})
