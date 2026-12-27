/**
 * 跟随会话后的投影补种（`session/projections`）。
 *
 * `todos`（任务清单）是 `summary:false` 的投影：`session/list` 与控制流 baseline
 * 都不带它，APK 只能靠跟随时的精确快照拿到。这些测试钉住：
 *   - 跟随成功后确实会调一次 `session/projections {request:{sessionId}}`；
 *   - 快照里的 `todos` 经 hub 合并后以 `session.updated` 推给已订阅设备；
 *   - 补投影失败不影响跟随本身（事件照常下发）。
 *
 * @module dsh-gateway/test/todos.test
 */

import assert from 'node:assert/strict'
import { after, before, describe, it } from 'node:test'

import {
  StreamClient,
  createResources,
  libStatus,
  request,
  startGateway,
  waitForDsh,
  waitForHealth,
} from './helper.mjs'
import { MockDsh } from './mock-dsh.mjs'

const REQUIRED = ['index.js', 'hub.js', 'dsh.js', 'http.js', 'ws.js']
const status = await libStatus()
const missing = REQUIRED.filter((name) => status.missing.includes(name))
const reason = missing.length === 0 ? undefined : `lib modules not implemented yet: ${missing.join(', ')}`

/** Connect to `/v1/stream` of a gateway base URL. */
function streamUrl(base) {
  return `${base.replace(/^http/, 'ws')}/v1/stream`
}

describe('session projection seeding', { skip: reason }, () => {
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
    const started = await startGateway({ mock, resources, config: { ringSize: 32 } })
    gateway = started.gateway
    base = started.lanBase
    await waitForHealth(base)
    await waitForDsh(gateway)
  })

  after(async () => {
    await resources.disposeAll()
  })

  /** Open one stream client (registered for teardown). */
  async function connect() {
    const client = await StreamClient.connect(streamUrl(base))
    resources.add(() => client.close())
    return client
  }

  it('seeds summary:false projections after a successful follow', async () => {
    const todos = [
      { content: '写测试', status: 'completed' },
      { content: '跑通全量', status: 'in_progress' },
    ]
    mock.setResult('session/projections', {
      kind: 'sequenced',
      asOfSeq: 42,
      values: { todos },
    })
    const client = await connect()
    await client.waitForType('ready')
    client.send({ t: 'sub', id: 'sub-alpha', topic: 'session:s-alpha' })

    const frame = await client.waitForFrame(
      (item) => item.t === 'event'
        && item.topic === 'session:s-alpha'
        && item.kind === 'session.updated'
        && item.data?.summary?.projections?.values?.todos?.length === 2,
      { label: 'seeded todos session.updated' },
    )
    assert.deepEqual(frame.data.summary.projections.values.todos, todos)
    // 精确快照：wire args 是 `{request:{sessionId}}`，且每个会话只补一次。
    assert.deepEqual(mock.lastCall('session/projections').args, {
      request: { sessionId: 's-alpha' },
    })
    assert.equal(mock.callsFor('session/projections').length, 1)
  })

  it('keeps following when the projection read fails', async () => {
    mock.failMethod('session/projections', {
      code: 'transport_error',
      message: 'projection read exploded',
    })
    const readsBefore = mock.callsFor('session/projections').length
    const client = await connect()
    await client.waitForType('ready')
    const before = client.frames.length
    client.send({ t: 'sub', id: 'sub-beta', topic: 'session:s-beta' })
    // 跟随自己的事件必须照常到达：补投影失败只记 debug，不能影响订阅。
    mock.sessionEvent('s-beta', 'turn/start', { turn: 9 })
    const event = await client.waitForFrame(
      (item) => item.t === 'event'
        && item.topic === 'session:s-beta'
        && item.kind === 'turn.start'
        && item.data?.turn === 9,
      { label: 'turn.start after failed seeding', from: before },
    )
    assert.equal(event.kind, 'turn.start')
    assert.equal(mock.callsFor('session/projections').length, readsBefore + 1)
  })

  it('keeps seeded summary:false projections when GET /v1/sessions refreshes the hub', async () => {
    const timeline = {
      trees: [
        {
          id: 'tree-refresh',
          title: '刷新保留测试',
          description: '',
          tasks: [],
          createdAt: 1_700_000_000_000,
        },
      ],
      annotations: [],
      activeTreeId: 'tree-refresh',
      reports: [],
      error: null,
    }
    const todos = [{ content: '刷新后仍在', status: 'in_progress' }]
    mock.setResult('session/projections', {
      kind: 'sequenced',
      asOfSeq: 60,
      values: { timeline, todos },
    })
    const client = await connect()
    await client.waitForType('ready')
    client.send({ t: 'sub', id: 'sub-refresh', topic: 'session:s-gamma' })
    await client.waitForFrame(
      (item) => item.t === 'event'
        && item.topic === 'session:s-gamma'
        && item.kind === 'session.updated'
        && item.data?.summary?.projections?.values?.timeline?.activeTreeId === 'tree-refresh',
      { label: 'seeded timeline session.updated' },
    )

    // rc.5 的 session/list 行带 projections，但只有 summary 投影 hints。
    // 直接改 mock 的 session/list 数据：setSessions 会顺带推一份控制流 baseline，
    // 而真实 DSH 的 baseline 会带完整 timeline；这里只模拟 REST 刷新。
    mock.sessions.push({
      sessionId: 's-gamma',
      updatedAt: 1_700_000_600_000,
      running: false,
      blank: false,
      agentAvailable: true,
      formatStatus: 'current',
      cwd: 'E:/work/gamma',
      projections: {
        kind: 'sequenced',
        asOfSeq: 61,
        values: { title: 'gamma 刷新标题', workingDirectory: 'E:/work/gamma' },
      },
    })
    const seeded = gateway.hub.getSessions().find((session) => session.sessionId === 's-gamma')
    assert.deepEqual(seeded?.projections?.values?.timeline, timeline)
    const response = await request(base, '/v1/sessions')
    assert.equal(response.status, 200)
    assert.equal(response.json.ok, true)

    const cached = gateway.hub.getSessions().find((session) => session.sessionId === 's-gamma')
    assert.equal(cached?.title, 'gamma 刷新标题')
    assert.deepEqual(cached?.projections?.values?.timeline, timeline)
    assert.deepEqual(cached?.projections?.values?.todos, todos)
  })
})
