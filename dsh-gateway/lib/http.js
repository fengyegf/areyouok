/**
 * The two HTTP(S) listeners of the gateway, the whole `/v1` REST surface, and
 * the management API behind the in-app configuration page.
 *
 *   - LAN edge: `config.httpPort` (0 = disabled), plain HTTP, private sources
 *     only (the `/v1/pair` route is the only pre-auth endpoint),
 *   - public edge: `config.httpsPort` (0 = disabled), TLS with the self-signed
 *     material from `tls.js`, every route requires a device Bearer token
 *     except `/v1/pair`,
 *   - the management API is **not** served here: there is no standalone admin
 *     page any more. `index.js` mounts those JSON routes on the DSH host web
 *     server (`mountPanel`), so the Web UI calls them from its own origin and
 *     the browser half can render the panel inside the Plugins page.
 *
 * The DSH side is reached exclusively through the injected `dsh` client
 * (`POST /api/<method>` + follow streams); this file never touches DSH
 * internals. `dsh` is wired by `index.js` *after* `start()`, so it may be
 * `null` for a short window and every data-plane route then answers
 * `503 dsh_unavailable`.
 *
 * All responses use one envelope: `{ok:true, ...payload}` on success and
 * `{ok:false, error:{code,message}}` on failure. No stack traces, tokens,
 * cookies or message bodies are ever logged.
 *
 * @module dsh-gateway/lib/http
 */

import { createServer as createHttpServer } from 'node:http'
import { createServer as createHttpsServer } from 'node:https'
import { extname, isAbsolute, join, resolve } from 'node:path'
import {
  HttpError,
  normalizeDomainList,
  normalizeOrigin,
  readJsonBody,
  uuid,
  writeJson,
} from './util.js'
import {
  buildPairingView,
  buildState,
  enumerateAddresses,
  formatHost,
  normalizePairingMode,
  pairingUri,
  preferStable,
} from './panel.js'
import { filesOfContent, imagesOfContent } from './normalize.js'
import {
  TRANSLATE_TARGETS,
  TranslationError,
  normalizeProvider,
  normalizeTarget,
} from './translate.js'
import {
  certificateBase64Url,
  ensureTlsMaterial,
  formatFingerprint,
  readDomainsFile,
  writeDomainsFile,
} from './tls.js'

/** DSH version this plugin was verified against. */
export const DSH_VERSION = '0.2.2-rc.1'

/** Gateway package version (kept in sync with package.json by hand). */
export const GATEWAY_VERSION = '0.3.0'

/** `/v1` protocol version. */
export const PROTOCOL_VERSION = 1

/** Approval outcomes accepted by DSH's `$events/result`. */
const APPROVAL_VALUES = new Set(['allowed-once', 'rejected', 'cancelled', 'unavailable'])

/** Request body cap. */
const BODY_LIMIT = 1_048_576

/** /v1/pki/* 限流：每源 IP 每分钟请求数（契约 §5.1 的 429）。 */
const PKI_RATE_PER_MINUTE_IP = 20

/** /v1/pki/* 限流：全局每分钟请求数。 */
const PKI_RATE_PER_MINUTE_GLOBAL = 60

/** 公网 TLS 握手失败日志去重窗口（扫描器/无证书客户端不应刷屏）。 */
const TLS_ERROR_LOG_INTERVAL_MS = 30_000

/** Default page size for the messages route. */
const DEFAULT_MESSAGE_LIMIT = 50

/** Hard page size cap. */
const MAX_MESSAGE_LIMIT = 200

/** 活动面板：子智能体上限（契约 docs/team-activity-panel.md §2.1）。 */
const ACTIVITY_SUBAGENT_LIMIT = 50

/** 活动面板：后台任务上限（契约 §2.1）。 */
const ACTIVITY_JOB_LIMIT = 50

/** 活动面板：子代理树 BFS 的会话硬上限（防御异常数据把 CPU 拉满）。 */
const ACTIVITY_MAX_TREE_NODES = 500

/** DSH subagentCatalog 的子代理模式；external 没有本地子会话，不会出现在 activity 里。 */
const SUBAGENT_MODE_VALUES = new Set(['one-shot', 'continuable', 'unknown'])

/** Preset value shape accepted by `/v1/sessions/{id}/permission` (`[a-z0-9-]+`). */
const PRESET_VALUE_PATTERN = /^[a-z0-9-]+$/

/** `/v1/sessions/{id}/goal` 接受的四个写操作。 */
const GOAL_ACTIONS = new Set(['edit', 'pause', 'resume', 'clear'])

/**
 * `goals/*` 的链路层失败码：DSH 回环断了 / 超时 / 请求被取消。宿主根本没有该
 * 端点的情况（未声明的 `/api/<method>` 直接 404，`dsh.js` 映射成 `not_found` +
 * `HTTP 404`）由 {@link ApiServer} 的 #goalCall 单独识别。这类错误客户端应稍后
 * 重试，而不是把它当作用户操作失败。
 */
const GOAL_UNAVAILABLE_CODES = new Set(['transport_error', 'timeout', 'aborted', 'not_connected', 'unavailable'])

/** Stored-image attachment ids are opaque tokens; reject path-ish characters. Real DSH ids are `sha256:<hex>`, so `:` must stay allowed. */
const ATTACHMENT_ID_PATTERN = /^[A-Za-z0-9._:-]{1,200}$/

/** Media types the preview route will echo back (anything else is refused). */
const IMAGE_MEDIA_TYPE_PATTERN = /^image\/[a-z0-9.+-]{1,64}$/i

/** File extensions the session-image preview route may read. */
const PREVIEW_IMAGE_TYPES = new Map([
  ['.png', 'image/png'],
  ['.jpg', 'image/jpeg'],
  ['.jpeg', 'image/jpeg'],
  ['.webp', 'image/webp'],
  ['.gif', 'image/gif'],
  ['.bmp', 'image/bmp'],
  ['.avif', 'image/avif'],
])

/** Upper bound for one preview read (bytes). */
const MAX_PREVIEW_BYTES = 16 * 1024 * 1024

/** Upper bound for one upload the gateway buffers before handing it to DSH. */
const MAX_UPLOAD_BYTES = 32 * 1024 * 1024

/** Hard cap on how many files one prompt may cite. */
const MAX_FILES_PER_MESSAGE = 16

/** Staged upload receipts are opaque host tokens; reject anything path-ish. */
const RECEIPT_ID_PATTERN = /^[A-Za-z0-9._:-]{1,200}$/

/** @returns {boolean} 是否为普通对象（非数组、非 null）。 */
function isRecord(value) {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/** Route table: [method, path pattern, handler name]. */
const ROUTES = [
  ['GET', /^\/v1\/health$/, 'health'],
  ['POST', /^\/v1\/pair$/, 'pair'],
  ['GET', /^\/v1\/pki\/ca$/, 'pkiCa'],
  ['POST', /^\/v1\/pki\/enroll$/, 'pkiEnroll'],
  ['GET', /^\/v1\/workspaces$/, 'workspaces'],
  ['GET', /^\/v1\/sessions$/, 'sessionsList'],
  ['POST', /^\/v1\/sessions$/, 'sessionsCreate'],
  ['GET', /^\/v1\/sessions\/([^/]+)\/state$/, 'sessionState'],
  ['GET', /^\/v1\/sessions\/([^/]+)\/messages$/, 'messagesList'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/messages$/, 'messagesSend'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/files$/, 'fileUpload'],
  ['GET', /^\/v1\/sessions\/([^/]+)\/attachments\/([^/]+)$/, 'attachment'],
  ['GET', /^\/v1\/sessions\/([^/]+)\/image$/, 'sessionImage'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/interrupt$/, 'sessionInterrupt'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/model$/, 'sessionModel'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/permission$/, 'sessionPermission'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/team$/, 'sessionTeam'],
  ['POST', /^\/v1\/sessions\/([^/]+)\/goal$/, 'sessionGoal'],
  ['GET', /^\/v1\/sessions\/([^/]+)\/activity$/, 'sessionActivity'],
  ['GET', /^\/v1\/models$/, 'models'],
  ['GET', /^\/v1\/permissions$/, 'permissions'],
  ['GET', /^\/v1\/interventions$/, 'interventions'],
  ['POST', /^\/v1\/interventions\/([^/]+)\/answer$/, 'interventionAnswer'],
  ['GET', /^\/v1\/events$/, 'events'],
  ['GET', /^\/v1\/translate\/providers$/, 'translateProviders'],
  ['POST', /^\/v1\/translate$/, 'translate'],
]

/** Strip characters a display name should never carry into the panel. */
function cleanName(value, fallback = '') {
  if (typeof value !== 'string') return fallback
  // eslint-disable-next-line no-control-regex
  const cleaned = value.replace(/[\u0000-\u001f\u007f]/g, '').trim()
  return cleaned === '' ? fallback : cleaned.slice(0, 64)
}

/** Parse an integer query parameter, or `fallback` when absent/invalid. */
function intParam(value, fallback = null, min = -Infinity, max = Infinity) {
  if (value === null || value === undefined || value === '') return fallback
  const parsed = Number.parseInt(String(value), 10)
  if (!Number.isFinite(parsed)) return fallback
  return Math.min(max, Math.max(min, Math.trunc(parsed)))
}

/** Decode one path segment, or throw a 400. */
function decodeSegment(value) {
  try {
    return decodeURIComponent(String(value))
  } catch {
    throw new HttpError(400, 'invalid_request', 'malformed path parameter')
  }
}

/**
 * session/events 的 address：子代理会话必须用 subagent 变体，普通会话用 session 变体。
 *
 * DSH SessionAddress 联合类型（dsh-api-session-controller 的 session/events 参数
 * schema）= {kind:'session',sessionId} |
 * {kind:'subagent',parentSessionId,childSessionId,mode:'one-shot'|'continuable'|'unknown'}。
 * 子代理 id 走普通 session 地址会被宿主拒绝（网关回 502），这是 DSH 的地址校验。
 *
 * 规则（契约 §5.1）：parent 与 mode 同时给出才切 subagent 地址；缺任一个按旧行为走
 * session 地址；mode 非法直接 400 invalid_request。
 *
 * @param {string} sessionId - 目标会话（子代理时是 childSessionId）。
 * @param {URL} url - 请求 URL（读 parent / mode query）。
 * @returns {{kind:string, sessionId?:string, parentSessionId?:string, childSessionId?:string, mode?:string}}
 */
function messageAddressOf(sessionId, url) {
  const parentSessionId = String(url.searchParams.get('parent') ?? '').trim()
  const mode = String(url.searchParams.get('mode') ?? '').trim()
  if (mode !== '' && !SUBAGENT_MODE_VALUES.has(mode)) {
    throw new HttpError(400, 'invalid_request', 'mode must be one of one-shot, continuable, unknown')
  }
  if (parentSessionId === '' || mode === '') return { kind: 'session', sessionId }
  return { kind: 'subagent', parentSessionId, childSessionId: sessionId, mode }
}

/**
 * Read one raw binary request body.
 *
 * Uploads are the only `/v1` route that carries bytes instead of JSON, so this
 * mirrors `readJsonBody` (same 400/413 mapping) without parsing anything.
 *
 * @param {import('node:http').IncomingMessage} req
 * @param {number} [limit] - byte cap.
 * @returns {Promise<Buffer>}
 * @throws {HttpError} 400 `invalid_request` / 413 `payload_too_large`.
 */
function readRawBody(req, limit = MAX_UPLOAD_BYTES) {
  return new Promise((resolve, reject) => {
    const chunks = []
    let size = 0
    let settled = false
    const fail = (error) => {
      if (settled) return
      settled = true
      req.removeAllListeners('data')
      req.removeAllListeners('end')
      req.removeAllListeners('error')
      reject(error)
    }
    req.on('data', (chunk) => {
      size += chunk.length
      if (size > limit) {
        fail(new HttpError(413, 'payload_too_large', 'request body too large'))
        return
      }
      chunks.push(chunk)
    })
    req.on('end', () => {
      if (settled) return
      settled = true
      resolve(Buffer.concat(chunks))
    })
    req.on('error', (error) => fail(new HttpError(400, 'invalid_request', error?.message)))
  })
}

/**
 * Normalize the `files` array of a send body into staged receipt ids.
 *
 * Two shapes are accepted so clients can keep their JSON small: a plain string
 * (the receipt id) or `{receiptId}` (`{"files":[{"receiptId":"…"}]}`). Unknown
 * shapes are rejected instead of silently dropping the user's attachment.
 *
 * @param {unknown} value - `files` / `attachments` from the request body.
 * @returns {string[]} distinct receipt ids in request order.
 * @throws {HttpError} 400 `invalid_request`.
 */
function receiptIdsOf(value) {
  if (value === undefined || value === null) return []
  if (!Array.isArray(value)) throw new HttpError(400, 'invalid_request', 'files must be an array')
  if (value.length > MAX_FILES_PER_MESSAGE) {
    throw new HttpError(400, 'invalid_request', `at most ${MAX_FILES_PER_MESSAGE} files per message`)
  }
  const ids = []
  for (const item of value) {
    const receiptId = typeof item === 'string'
      ? item.trim()
      : isRecord(item) && typeof item.receiptId === 'string' ? item.receiptId.trim() : ''
    if (!RECEIPT_ID_PATTERN.test(receiptId)) {
      throw new HttpError(400, 'invalid_request', 'each file needs a valid receiptId')
    }
    if (!ids.includes(receiptId)) ids.push(receiptId)
  }
  return ids
}

/**
 * Write one binary preview body.
 *
 * `private, no-store` keeps the bytes out of proxies and device caches: the
 * image stays a preview of the PC file, not a copy of it.
 */
function writeBinary(res, status, buffer, contentType) {
  if (res.headersSent || res.writableEnded) return
  res.writeHead(status, {
    'content-type': contentType,
    'content-length': String(buffer.byteLength),
    'cache-control': 'private, no-store',
    'x-content-type-options': 'nosniff',
  })
  res.end(buffer)
}

/** Extract the selectable preset values from a `permissionPresets/catalog` value. */
function catalogPresetValues(catalog) {
  if (catalog === null || typeof catalog !== 'object' || !Array.isArray(catalog.options)) return []
  const values = []
  for (const option of catalog.options) {
    if (option === null || typeof option !== 'object') continue
    if (typeof option.value === 'string' && option.value !== '') values.push(option.value)
  }
  return values
}

// ---------------------------------------------------------------------------
// 团队活动面板（GET /v1/sessions/{id}/activity）整形
//
// 只做「读 hub 缓存 + 裁剪成契约字段」，不发任何 DSH RPC：面板打开期间 2s 轮询
// 一次，不能让手机把 PC 的回环 RPC 打爆。
// ---------------------------------------------------------------------------

/** 宽松取字符串（非字符串一律 ''）。 */
function textOf(value) {
  return typeof value === 'string' ? value : ''
}

/** 宽松取有限数字，缺省 null。 */
function numOf(value) {
  return typeof value === 'number' && Number.isFinite(value) ? value : null
}

/** 会话标题：顶层 title，否则 projections.values.title，否则 ''。 */
function activityTitleOf(summary) {
  const title = textOf(summary?.title)
  if (title !== '') return title
  const values = summary?.projections?.values
  return values !== null && typeof values === 'object' ? textOf(values.title) : ''
}

/**
 * 会话当前模型路由。
 *
 * DSH modelSelection 投影的 wire 视图是 {lastUsed, next}
 * （dsh-agent/src/model-selection.ts），旧笔记里写的是 current：三者都兜一遍，
 * 读不到就是 {model:null, reasoningEffort:null}。
 */
function activityModelOf(summary) {
  const values = summary?.projections?.values
  const selection = values !== null && typeof values === 'object' ? values.modelSelection : null
  if (selection === null || typeof selection !== 'object') return { model: null, reasoningEffort: null }
  for (const candidate of [selection.current, selection.next, selection.lastUsed]) {
    if (candidate === null || typeof candidate !== 'object') continue
    const model = textOf(candidate.model)
    if (model === '') continue
    const effort = textOf(candidate.reasoningEffort)
    return { model, reasoningEffort: effort === '' ? null : effort }
  }
  return { model: null, reasoningEffort: null }
}

/**
 * 根会话 agentTeam 投影的裁剪视图。
 *
 * 没有该投影（旧 DSH / 非根会话）→ null。tasks 去掉 deleted（投影侧已过滤，
 * 这里再兜一次）并只保留面板要展示的字段；ownerId/ownerName 缺省为 null。
 */
function activityTeamOf(root) {
  const values = root?.projections?.values
  const team = values !== null && typeof values === 'object' ? values.agentTeam : null
  if (team === null || typeof team !== 'object') return null
  const rawTasks = Array.isArray(team.tasks) ? team.tasks : []
  const tasks = []
  for (const task of rawTasks) {
    if (task === null || typeof task !== 'object') continue
    const id = textOf(task.id)
    if (id === '') continue
    const status = textOf(task.status)
    if (status === '' || status === 'deleted') continue
    tasks.push({
      id,
      subject: textOf(task.subject),
      status,
      ownerId: textOf(task.ownerId) || null,
      ownerName: textOf(task.ownerName) || null,
      revision: numOf(task.revision) ?? 0,
    })
  }
  const failure = textOf(team.failure)
  return { enabled: team.enabled === true, failure: failure === '' ? null : failure, tasks }
}

/**
 * 子代理模式：用直接父会话的 subagentCatalog 投影按子会话 id 匹配。
 *
 * DSH 的 catalog 是父会话上的 projections.values.subagentCatalog
 * （SubagentCatalogEntry[] = {id, createdAt, mode:'one-shot'|'external'|'continuable'|'unknown',
 * label?, name?}）。父会话没有该投影、匹配不到、或模式是 external 时回退 'unknown'。
 *
 * @param {object|undefined} parentSummary - 子代理的直接父会话摘要。
 * @param {string} childId - 子会话 id。
 * @returns {'one-shot'|'continuable'|'unknown'}
 */
function activitySubagentModeOf(parentSummary, childId) {
  if (childId === '') return 'unknown'
  const values = parentSummary?.projections?.values
  const catalog = values !== null && typeof values === 'object' ? values.subagentCatalog : null
  if (!Array.isArray(catalog)) return 'unknown'
  for (const entry of catalog) {
    if (entry === null || typeof entry !== 'object') continue
    if (textOf(entry.id) !== childId) continue
    const mode = textOf(entry.mode)
    return SUBAGENT_MODE_VALUES.has(mode) ? mode : 'unknown'
  }
  return 'unknown'
}

/**
 * 按 parentSessionId 自根向下 BFS，收集根会话的全部后代会话与深度。
 *
 * @param {object[]} sessions - hub.getSessions() 的摘要快照。
 * @param {string} rootId - 根会话 id。
 * @returns {{root: object|null, nodes: Array<{summary: object, depth: number}>, byId: Map<string, object>}}
 *   root === null 表示 hub 里没有这个会话（调用方回 404）。
 */
function activityTreeOf(sessions, rootId) {
  const byId = new Map()
  for (const summary of sessions) {
    if (summary === null || typeof summary !== 'object') continue
    const sessionId = textOf(summary.sessionId)
    if (sessionId !== '') byId.set(sessionId, summary)
  }
  const root = byId.get(rootId)
  if (root === undefined) return { root: null, nodes: [], byId }

  const children = new Map()
  for (const summary of byId.values()) {
    const parentId = textOf(summary.parentSessionId)
    if (parentId === '') continue
    const bucket = children.get(parentId)
    if (bucket === undefined) children.set(parentId, [summary])
    else bucket.push(summary)
  }

  const nodes = []
  const visited = new Set([rootId])
  let frontier = [{ id: rootId, depth: 0 }]
  while (frontier.length > 0) {
    const next = []
    for (const node of frontier) {
      const kids = children.get(node.id)
      if (kids === undefined) continue
      for (const kid of kids) {
        const kidId = textOf(kid.sessionId)
        if (kidId === '' || visited.has(kidId)) continue
        visited.add(kidId)
        nodes.push({ summary: kid, depth: node.depth + 1 })
        next.push({ id: kidId, depth: node.depth + 1 })
        if (nodes.length >= ACTIVITY_MAX_TREE_NODES) return { root, nodes, byId }
      }
    }
    frontier = next
  }
  return { root, nodes, byId }
}

/** 一条后代会话 → subagents[] 条目。 */
function activitySubagentOf(summary, depth, mode) {
  const model = activityModelOf(summary)
  return {
    id: textOf(summary.sessionId),
    parentSessionId: textOf(summary.parentSessionId) || null,
    mode: SUBAGENT_MODE_VALUES.has(mode) ? mode : 'unknown',
    title: activityTitleOf(summary),
    running: summary.running === true,
    updatedAt: numOf(summary.updatedAt),
    model: model.model,
    reasoningEffort: model.reasoningEffort,
    depth,
  }
}

/** 一条 tracked job → jobs[] 条目（subagent = owner 是否为子会话）。 */
function activityJobOf(job, rootId) {
  return {
    id: textOf(job.jobId),
    sessionId: textOf(job.sessionId),
    kind: textOf(job.kind),
    label: textOf(job.label),
    status: textOf(job.status),
    detail: textOf(job.detail) || null,
    startedAt: numOf(job.startedAt) ?? 0,
    finishedAt: numOf(job.finishedAt),
    subagent: textOf(job.sessionId) !== rootId,
  }
}

/**
 * Join the answer text blocks of a DSH content array into plain text.
 *
 * `reasoning` / `thinking` blocks are NOT answer text and are returned by
 * {@link reasoningOfContent} instead, so clients can show the thinking chain
 * separately (collapsed) instead of mixing it into the reply.
 */
function textOfContent(content) {
  if (typeof content === 'string') return content.trim()
  if (!Array.isArray(content)) return ''
  const parts = []
  for (const block of content) {
    if (block === null || typeof block !== 'object') continue
    if (typeof block.text !== 'string') continue
    if (block.type === undefined || block.type === 'text') parts.push(block.text)
  }
  return parts.join('\n').trim()
}

/** Join the reasoning / thinking blocks of a DSH content array into plain text. */
function reasoningOfContent(content) {
  if (!Array.isArray(content)) return ''
  const parts = []
  for (const block of content) {
    if (block === null || typeof block !== 'object') continue
    if (typeof block.text !== 'string') continue
    if (block.type === 'reasoning' || block.type === 'thinking') parts.push(block.text)
  }
  return parts.join('\n').trim()
}

/** Attach a non-empty `reasoning` field to a `/v1` message. */
function withReasoning(message, content) {
  const reasoning = reasoningOfContent(content)
  if (reasoning !== '') message.reasoning = reasoning
  return message
}

/**
 * Attach the `images` array to a `/v1` message when the content has stored images.
 *
 * Each entry is the durable `ImageAttachmentRef` DSH keeps in the session record;
 * the client builds `<base>/v1/sessions/<id>/attachments/<attachmentId>?…` from it.
 */
function withImages(message, content) {
  const images = imagesOfContent(content)
  if (images.length > 0) message.images = images
  return message
}

/**
 * Attach the `files` array to a `/v1` message when the content has stored file
 * attachments (files the user attached to their prompt).
 *
 * Each entry is the durable `FileAttachmentRef` DSH keeps in the session
 * record; the client only needs the display name and byte count.
 */
function withFiles(message, content) {
  const files = filesOfContent(content)
  if (files.length > 0) message.files = files
  return message
}

/**
 * Map one DSH session event (`{type, seq, time, data}`) to a `/v1` message.
 * @returns {{seq:number, role:string, text:string, time:number, kind:string}|null}
 */
export function recordToMessage(record) {
  if (record === null || typeof record !== 'object') return null
  const event = record.type === 'event' && record.event !== null && typeof record.event === 'object'
    ? record.event
    : record
  const type = typeof event.type === 'string' ? event.type : ''
  const data = event.data !== null && typeof event.data === 'object' ? event.data : {}
  const seq = Number.isFinite(event.seq) ? Math.trunc(event.seq) : 0
  const time = Number.isFinite(event.time) ? Math.trunc(event.time) : 0
  switch (type) {
    case 'user/message':
      return withFiles(withImages({
        seq,
        role: 'user',
        text: textOfContent(data.content),
        time,
        kind: 'message',
        // 只透传来源标记（kind/summary/…），客户端用它区分真人消息与机器注入。
        ...(isRecord(data.source) ? { source: data.source } : {}),
      }, data.content), data.content)
    case 'assistant/message': {
      const content = data.message?.content ?? data.content
      return withImages(withReasoning({
        seq,
        role: 'assistant',
        text: textOfContent(content),
        time,
        kind: 'message',
      }, content), content)
    }
    case 'tool/result': {
      const message = data.message !== null && typeof data.message === 'object' ? data.message : {}
      const isError = message.isError === true || data.isError === true
      return withImages({
        seq,
        role: 'tool',
        text: textOfContent(message.content ?? data.content),
        time,
        kind: isError ? 'tool.error' : 'tool.result',
      }, message.content ?? data.content)
    }
    case 'tool/call':
      return {
        seq,
        role: 'tool',
        text: typeof data.name === 'string' ? data.name : 'tool',
        time,
        kind: 'tool.call',
      }
    default:
      return null
  }
}

/** Map one hub-cached message/event to a `/v1` message. */
function hubCachedMessage(item) {
  if (item === null || typeof item !== 'object') return null
  if (item.role === 'assistant') {
    const kind = typeof item.kind === 'string' && item.kind !== 'message.assistant' ? item.kind : 'message'
    const message = {
      seq: Number.isFinite(item.seq) ? Math.trunc(item.seq) : 0,
      role: 'assistant',
      text: typeof item.text === 'string' ? item.text : '',
      time: Number.isFinite(item.time) ? Math.trunc(item.time) : 0,
      kind,
    }
    if (typeof item.reasoning === 'string' && item.reasoning !== '') message.reasoning = item.reasoning
    return withImages(message, item.message?.content)
  }
  if (typeof item.role === 'string' && (item.role === 'user' || item.role === 'tool')) {
    const kind = typeof item.kind === 'string' && item.kind !== 'message.user' && item.kind !== 'message.assistant'
      ? item.kind
      : 'message'
    return withFiles(withImages({
      seq: Number.isFinite(item.seq) ? Math.trunc(item.seq) : 0,
      role: item.role,
      text: typeof item.text === 'string' ? item.text : '',
      time: Number.isFinite(item.time) ? Math.trunc(item.time) : 0,
      kind,
      ...(isRecord(item.message?.source) ? { source: item.message.source } : {}),
    }, item.message?.content), item.message?.content)
  }
  const kind = typeof item.kind === 'string' ? item.kind : ''
  const data = item.data !== null && typeof item.data === 'object' ? item.data : null
  if (data === null) return null
  if (kind === 'message.user') {
    const content = data.message?.content ?? data.content
    return withFiles(withImages({
      seq: Number.isFinite(item.seq) ? Math.trunc(item.seq) : 0,
      role: 'user',
      text: textOfContent(content),
      time: Number.isFinite(item.ts) ? Math.trunc(item.ts) : 0,
      kind: 'message',
      ...(isRecord(data.message?.source)
        ? { source: data.message.source }
        : isRecord(data.source) ? { source: data.source } : {}),
    }, content), content)
  }
  if (kind === 'message.assistant') {
    const content = data.message?.content ?? data.content
    return withImages(withReasoning({
      seq: Number.isFinite(item.seq) ? Math.trunc(item.seq) : 0,
      role: 'assistant',
      text: textOfContent(content),
      time: Number.isFinite(item.ts) ? Math.trunc(item.ts) : 0,
      kind: 'message',
    }, content), content)
  }
  return null
}

/**
 * Normalize the answer value for one pending intervention.
 * @throws {HttpError} 400 when the value does not fit the intervention kind.
 */
function normalizeAnswerValue(kind, value) {
  if (kind === 'question.request') {
    const answers = value !== null && typeof value === 'object' ? value.answers : undefined
    if (!Array.isArray(answers)) {
      throw new HttpError(400, 'invalid_request', 'question answers must be `{answers:[…]}`')
    }
    const sanitized = []
    for (const answer of answers) {
      if (answer === null || typeof answer !== 'object') continue
      const item = {}
      if (typeof answer.id === 'string' && answer.id !== '') item.id = answer.id
      else continue
      if (Array.isArray(answer.selected)) item.selected = answer.selected.map((entry) => String(entry))
      if (typeof answer.custom === 'string' && answer.custom !== '') item.custom = answer.custom
      sanitized.push(item)
    }
    return { answers: sanitized }
  }
  if (kind === 'approval.request') {
    if (typeof value !== 'string' || !APPROVAL_VALUES.has(value)) {
      throw new HttpError(400, 'invalid_request', 'approval value must be allowed-once/rejected/cancelled/unavailable')
    }
    return value
  }
  // Unknown kind: accept a primitive or plain object as-is.
  if (typeof value === 'string' || (value !== null && typeof value === 'object')) return value
  throw new HttpError(400, 'invalid_request', 'value must be a string or an object')
}

/**
 * ApiServer — the LAN/public HTTP(S) edges.
 */
export class ApiServer {
  /** Injected by index.js after the DSH client is created (may be null). */
  dsh = null

  /**
   * @param {object} deps
   * @param {import('@deepseek-ai/cordis').Context} [deps.ctx]
   * @param {Record<string, any>} deps.config
   * @param {{info?:Function,warn?:Function,error?:Function,debug?:Function}} [deps.logger]
   * @param {import('./hub.js').EventHub} deps.hub
   * @param {import('./auth.js').AuthService} deps.auth
   * @param {{key:string,cert:string,fingerprint:string}|null} [deps.tls]
   * @param {import('./mtls.js').ClientPki|null} [deps.pki] - client PKI for public-edge mTLS.
   * @param {string} [deps.dir]
   * @param {import('./translate.js').TranslationService} [deps.translate]
   * @param {import('./activity.js').ActivityTracker} [deps.activity]
   * @param {(req:any,socket:any,head:Buffer)=>void} [deps.onUpgrade]
   */
  constructor({ ctx, config, logger, hub, auth, tls, pki, dir, translate, activity, onUpgrade }) {
    this.ctx = ctx ?? null
    this.config = config ?? {}
    this.logger = logger ?? {}
    this.hub = hub
    this.auth = auth
    /** Anonymous translation backend (may be null in minimal test wiring). */
    this.translate = translate ?? null
    /** Background job tracker for the team activity panel (may be null in minimal test wiring). */
    this.activity = activity ?? null
    this.tls = tls ?? null
    /** 公网边的客户端 PKI（mTLS）；创建失败时 index.js 传 null → 公网边不启动。 */
    this.pki = pki ?? null
    this.dir = typeof dir === 'string' ? dir : ''
    /**
     * Where the panel's certificate names are stored, or `null` without a dir.
     *
     * The profile's `cordis.patch.yml` belongs to the DSH loader, so a name
     * saved in the panel has nowhere to live except the gateway's own data
     * directory. Persisting there is what makes it outlive a restart.
     */
    this.domainsFile = this.dir === '' ? null : join(this.dir, 'cert-domains.json')
    this.onUpgrade = typeof onUpgrade === 'function' ? onUpgrade : null

    /** @type {import('node:http').Server|null} */
    this.lanServer = null
    /** @type {import('node:https').Server|null} */
    this.publicServer = null
    this.lanPort = 0
    this.publicPort = 0
    this.started = false
    this.closed = false
    this.startedAt = Date.now()
    this.lastError = ''
    /**
     * Raw TCP sockets that were upgraded to WebSocket.
     *
     * `http.Server#close()` waits for ALL sockets, and upgraded sockets are not
     * tracked by `closeAllConnections()`; without destroying them a plugin
     * reload (HMR / dispose) hangs forever in the "unloading" state. Keep our
     * own set so {@link close} can terminate them immediately.
     */
    this.upgradedSockets = new Set()
    /** Runtime-only config overrides written by the in-app panel. */
    this.overrides = { lanRequirePairing: null, mdns: null, certDomains: null }
    // Names saved by a previous run sit under this run's config, so a restart
    // re-issues the certificate instead of forgetting what was typed.
    try {
      const saved = this.domainsFile === null ? [] : readDomainsFile(this.domainsFile)
      if (saved.length > 0) this.overrides.certDomains = saved
    } catch {
      // A corrupt file must never stop the gateway from booting.
    }
    /** Optional mDNS advertiser injected by index.js for status reporting. */
    this.mdns = null
    /**
     * Public addresses advertised on the previous pass.
     *
     * Interfaces come and go (Wi-Fi reconnect, a proxy TUN adapter appearing, a
     * rotating IPv6 privacy address). Remembering the previous pick keeps the
     * pairing view and the QR content stable instead of flipping between two
     * usable addresses on every poll.
     * @type {string[]}
     */
    this.advertisedPublic = []
    /** /v1/pki/* 领证限流状态（每源 IP + 全局滑动窗口）。 */
    this.pkiRate = { byIp: new Map(), global: [] }
    /** 公网 TLS 握手失败日志去重表（错误码 → 上次记录时间）。 */
    this.tlsErrors = new Map()
  }

  /** Both listeners in `[lanServer, publicServer]` order (null when disabled). */
  get servers() {
    return [this.lanServer, this.publicServer]
  }

  /** Effective config (config file + panel overrides). */
  effectiveConfig() {
    const config = { ...this.config }
    if (this.overrides.lanRequirePairing !== null) config.lanRequirePairing = this.overrides.lanRequirePairing
    if (this.overrides.mdns !== null) config.mdns = this.overrides.mdns
    if (Array.isArray(this.overrides.certDomains)) config.certDomains = this.overrides.certDomains
    return config
  }

  /**
   * Open the configured listeners.
   * @returns {Promise<{lanPort:number, publicPort:number}>} actually bound ports (0 = disabled).
   */
  async start() {
    if (this.started) return { lanPort: this.lanPort, publicPort: this.publicPort }
    this.started = true
    try {
      this.auth?.startSweeper?.()
    } catch (error) {
      this.logger.warn?.(`auth sweeper failed to start: ${error?.message ?? error}`)
    }

    const httpPort = Number(this.config.httpPort) || 0
    if (httpPort > 0) {
      const server = createHttpServer((req, res) => this.#handle(req, res, { secure: false }))
      this.#attachUpgrade(server)
      const address = await this.#bind(server, httpPort)
      this.lanServer = server
      this.lanPort = address?.port ?? httpPort
    }

    await this.#openPublic()

    return { lanPort: this.lanPort, publicPort: this.publicPort }
  }

  /** Close both listeners. Never throws. */
  async close() {
    if (this.closed) return
    this.closed = true
    try {
      this.auth?.stopSweeper?.()
    } catch {
      // ignore
    }
    const closeOne = (server) => new Promise((resolve) => {
      if (server === null) {
        resolve()
        return
      }
      try {
        server.closeAllConnections?.()
        server.closeIdleConnections?.()
      } catch {
        // ignore
      }
      try {
        server.close(() => resolve())
      } catch {
        resolve()
      }
      // `close()` 不会关闭已升级为 WebSocket 的原始 socket，不主动销毁会永久挂起。
      for (const socket of this.upgradedSockets) {
        try {
          socket.destroy()
        } catch {
          // ignore
        }
      }
      this.upgradedSockets.clear()
    })
    await Promise.all([closeOne(this.lanServer), closeOne(this.publicServer)])
    this.lanServer = null
    this.publicServer = null
  }

  /**
   * Open (or re-open) the public HTTPS listener from `this.tls`.
   *
   * Extracted from {@link start} so a certificate change can rebuild just this
   * listener: the material is immutable once a TLS server is listening, so the
   * old one has to go before the new names can be served. Disabled ports and a
   * missing TLS/PKI pair simply leave the listener closed.
   * @returns {Promise<void>}
   */
  async #openPublic() {
    const httpsPort = Number(this.config.httpsPort) || 0
    if (httpsPort <= 0) return
    if (this.tls === null || this.pki === null) {
      this.logger.warn?.('HTTPS port configured but the TLS material or client PKI is unavailable; public listener disabled')
      return
    }
    const server = createHttpsServer(
      { key: this.tls.key, cert: this.tls.cert, ...this.pki.tlsOptions() },
      (req, res) => this.#handle(req, res, { secure: true }),
    )
    this.#attachRevocation(server)
    this.#attachUpgrade(server)
    const address = await this.#bind(server, httpsPort)
    this.publicServer = server
    this.publicPort = address?.port ?? httpsPort
  }

  /** Close only the public listener, leaving the LAN edge serving. */
  async #closePublic() {
    const server = this.publicServer
    if (server === null) return
    this.publicServer = null
    this.publicPort = 0
    await new Promise((resolve) => {
      try {
        server.closeAllConnections?.()
        server.closeIdleConnections?.()
      } catch {
        // ignore
      }
      try {
        server.close(() => resolve())
      } catch {
        resolve()
      }
      for (const socket of this.upgradedSockets) {
        try {
          socket.destroy()
        } catch {
          // ignore
        }
      }
      this.upgradedSockets.clear()
    })
  }

  // ------------------------------------------------------------------ routing

  #url(req) {
    try {
      return new URL(String(req?.url ?? '/'), 'http://localhost')
    } catch {
      return new URL('http://localhost/')
    }
  }

  #attachUpgrade(server) {
    server.on('upgrade', (req, socket, head) => {
      try {
        if (this.closed) {
          socket.destroy()
          return
        }
        if (this.onUpgrade === null) {
          socket.destroy()
          return
        }
        this.upgradedSockets.add(socket)
        socket.on('close', () => this.upgradedSockets.delete(socket))
        // WebSocket upgrade 与普通请求共用 guard：把 peer 证书挂在 req 上再分发。
        req.clientCertificate = this.pki?.peerOf?.(req?.socket) ?? null
        this.onUpgrade(req, socket, head)
      } catch (error) {
        this.logger.warn?.(`upgrade dispatch failed: ${error?.message ?? error}`)
        try {
          socket.destroy()
        } catch {
          // ignore
        }
      }
    })
  }

  /**
   * 公网边的“撤销即断开”与握手失败日志。
   *
   * 握手成功后立刻查内存撤销表：命中就 `socket.destroy()`，不给任何 HTTP 响应
   * （契约 §9 的“连接级撤销”）。`tlsClientError` 只在 debug 记录，并按错误码
   * 去重（30s 窗口），避免扫描器/无证书客户端把日志刷爆。
   */
  #attachRevocation(server) {
    server.on('secureConnection', (socket) => {
      try {
        const peer = this.pki?.peerOf?.(socket)
        if (peer === null || peer === undefined) return
        if (!this.pki.isRevokedSerial(peer.serial)) return
        this.logger.info?.('rejected revoked client certificate serial=' + peer.serial)
        socket.destroy()
      } catch (error) {
        this.logger.debug?.('secureConnection check failed: ' + (error?.message ?? error))
      }
    })
    server.on('tlsClientError', (error) => {
      try {
        const code = String(error?.code ?? error?.message ?? 'unknown')
        const now = Date.now()
        const last = this.tlsErrors.get(code) ?? 0
        if (now - last < TLS_ERROR_LOG_INTERVAL_MS) return
        if (this.tlsErrors.size > 32) this.tlsErrors.clear()
        this.tlsErrors.set(code, now)
        this.logger.debug?.('public TLS handshake rejected (' + code + ')')
      } catch {
        // 日志去重不能反向影响握手路径
      }
    })
  }

  /** Bind one server, preferring dual-stack for wildcard hosts. */
  #bind(server, port) {
    const host = typeof this.config.host === 'string' && this.config.host !== '' ? this.config.host : '0.0.0.0'
    const wildcard = host === '0.0.0.0' || host === '::' || host === '*'
    if (!wildcard) return this.#listen(server, port, host)
    return this.#listen(server, port, '::', false).catch((error) => {
      this.logger.debug?.(`dual-stack bind unavailable (${error?.code ?? error?.message}); retrying IPv4`)
      return this.#listen(server, port, '0.0.0.0')
    })
  }

  #listen(server, port, host, ipv6Only) {
    return new Promise((resolve, reject) => {
      const onError = (error) => {
        cleanup()
        reject(error)
      }
      const onListening = () => {
        cleanup()
        let address = null
        try {
          address = server.address()
        } catch {
          address = null
        }
        resolve(address !== null && typeof address === 'object' ? address : { port })
      }
      const cleanup = () => {
        server.removeListener('error', onError)
        server.removeListener('listening', onListening)
      }
      server.once('error', onError)
      server.once('listening', onListening)
      try {
        const options = { port, host }
        if (ipv6Only !== undefined) options.ipv6Only = ipv6Only
        server.listen(options)
      } catch (error) {
        cleanup()
        reject(error)
      }
    })
  }

  /** Top-level request handler: CORS → guard → route → error envelope. */
  #handle(req, res, context) {
    try {
      const url = this.#url(req)
      const pathname = url.pathname
      if (req.method === 'OPTIONS') {
        this.#preflight(res, pathname)
        return
      }
      const verdict = this.auth?.guard?.({
        remoteAddress: req?.socket?.remoteAddress,
        localPort: req?.socket?.localPort,
        headers: req?.headers ?? {},
        path: pathname,
        // 公网边：TLSSocket 的 peer 证书；LAN 边为 null。
        clientCertificate: this.pki?.peerOf?.(req?.socket) ?? null,
      }) ?? { ok: false, status: 503, code: 'dsh_unavailable', message: 'gateway is not ready' }
      if (verdict.ok !== true) {
        this.#writeError(res, verdict.status ?? 403, verdict.code ?? 'forbidden_source', verdict.message)
        return
      }
      if (verdict.device !== null && verdict.device !== undefined) {
        try {
          this.auth?.touch?.(verdict.device.deviceId, { remoteAddress: req?.socket?.remoteAddress })
        } catch {
          // activity bookkeeping must never fail a request
        }
      }
      let matched = null
      let pathMatched = null
      for (const [method, pattern, name] of ROUTES) {
        const found = pattern.exec(pathname)
        if (found === null) continue
        if (method === req.method) {
          matched = { method, name, params: found.slice(1) }
          break
        }
        if (pathMatched === null) pathMatched = { method, name }
      }
      if (matched === null) {
        if (pathMatched !== null) {
          writeJson(res, 405, {
            ok: false,
            error: { code: 'invalid_request', message: `method ${req.method} is not allowed here` },
          }, { allow: pathMatched.method })
        } else {
          this.#writeError(res, 404, 'not_found', 'no such endpoint')
        }
        return
      }
      const handler = this[`h${matched.name.slice(0, 1).toUpperCase()}${matched.name.slice(1)}`]
      if (typeof handler !== 'function') {
        this.#writeError(res, 500, 'internal_error', 'internal error')
        return
      }
      Promise.resolve(handler.call(this, { req, res, url, params: matched.params, verdict, ...context }))
        .catch((error) => this.#handleError(req, res, error))
    } catch (error) {
      this.#handleError(req, res, error)
    }
  }

  #preflight(res, pathname) {
    if (!pathname.startsWith('/v1/') && pathname !== '/v1') {
      this.#writeError(res, 404, 'not_found', 'no such endpoint')
      return
    }
    if (res.headersSent || res.destroyed) return
    res.writeHead(204, {
      'access-control-allow-origin': '*',
      'access-control-allow-methods': 'GET,POST,PATCH,DELETE,OPTIONS',
      'access-control-allow-headers': 'authorization, content-type',
      'access-control-max-age': '600',
      'cache-control': 'no-store',
    })
    res.end()
  }

  /** Map errors into the shared `{ok:false,error:{…}}` envelope. */
  #handleError(req, res, error) {
    if (res.headersSent || res.writableEnded) {
      try {
        res.destroy()
      } catch {
        // ignore
      }
      return
    }
    if (error instanceof HttpError) {
      this.#writeError(res, error.status, error.code, error.message)
      return
    }
    if (error instanceof TranslationError) {
      this.#writeError(res, error.status, error.code, error.message)
      return
    }
    const mapped = this.#mapDshError(error)
    if (mapped !== null) {
      this.#writeError(res, mapped.status, mapped.code, mapped.message)
      return
    }
    this.logger.error?.(`${req?.method ?? '?'} ${req?.url ?? '?'} failed: ${error?.name ?? 'Error'}: ${error?.message ?? error}`)
    this.lastError = 'internal_error'
    // Never leak stacks or DSH internals to a remote client.
    this.#writeError(res, 500, 'internal_error', 'internal error')
  }

  /** Map a `DshCallError` (or transport failure) into an HTTP error. */
  #mapDshError(error) {
    if (error === null || typeof error !== 'object') return null
    const isDshError = error.name === 'DshCallError' || (typeof error.method === 'string' && typeof error.code === 'string')
    if (!isDshError) return null
    const code = String(error.code ?? '')
    if (this.dsh === null || this.dsh?.connected === false || code === 'not_connected' || code === 'unavailable') {
      return { status: 503, code: 'dsh_unavailable', message: 'the DSH link is unavailable' }
    }
    if (code === 'attachment/not-found' || code === 'not_found' || code === 'session_not_found' ||
      code === 'ATTACHMENT_NOT_FOUND') {
      return { status: 404, code: 'not_found', message: 'not found' }
    }
    // DSH 把附件读取失败统一成 `session/attachment-invalid`，真正的原因在
    // `details.reason`（`ATTACHMENT_NOT_FOUND` / `IMAGE_TOO_LARGE` / …）。
    if (code === 'session/attachment-invalid') {
      const reason = String(error.details?.details?.reason ?? error.details?.reason ?? '')
      if (reason === 'ATTACHMENT_NOT_FOUND') return { status: 404, code: 'not_found', message: 'not found' }
      if (reason === 'IMAGE_TOO_LARGE' || reason === 'IMAGES_TOO_LARGE' || reason === 'IMAGE_TOO_MANY_PIXELS') {
        return { status: 413, code: 'too_large', message: 'the image is too large to preview' }
      }
      return { status: 400, code: 'invalid_request', message: 'the attachment reference is not valid' }
    }
    if (code === 'attachment/type-mismatch' || code === 'IMAGE_TYPE_MISMATCH' ||
      code === 'INVALID_ATTACHMENT_REF') {
      return { status: 400, code: 'invalid_request', message: 'the attachment reference is not valid' }
    }
    if (code === 'IMAGE_TOO_LARGE' || code === 'IMAGES_TOO_LARGE' || code === 'IMAGE_TOO_MANY_PIXELS') {
      return { status: 413, code: 'too_large', message: 'the image is too large to preview' }
    }
    if (code === 'forbidden') return { status: 403, code: 'forbidden', message: 'the file is not readable' }
    if (code === 'too_large') return { status: 413, code: 'too_large', message: 'the file is too large to preview' }
    if (code === 'invalid_request' || code === 'invalid_argument' || code === 'bad_request') {
      return { status: 400, code: 'invalid_request', message: 'the DSH rejected the request as invalid' }
    }
    if (code === 'already_settled' || code === 'settled') {
      return { status: 409, code: 'already_resolved', message: 'the intervention was already handled' }
    }
    if (code === 'unauthenticated' || code === 'forbidden') {
      return { status: 503, code: 'dsh_unavailable', message: 'the gateway could not authenticate to DSH' }
    }
    return { status: 502, code: 'dsh_error', message: 'the DSH rejected the request' }
  }

  #writeError(res, status, code, message) {
    writeJson(res, status, { ok: false, error: { code, message: message ?? code } })
  }

  /** Require a started, connected DSH client. */
  #dsh() {
    if (this.dsh === null || this.dsh === undefined) {
      throw new HttpError(503, 'dsh_unavailable', 'the DSH link is not ready yet')
    }
    if (this.dsh.connected === false) {
      throw new HttpError(503, 'dsh_unavailable', 'the DSH link is currently disconnected')
    }
    return this.dsh
  }

  /** Call one hub method without letting a hub bug break the HTTP edge. */
  #hubCall(name, args = []) {
    try {
      const fn = this.hub?.[name]
      if (typeof fn !== 'function') return undefined
      return fn.apply(this.hub, args)
    } catch (error) {
      this.logger.debug?.(`hub.${name} failed: ${error?.message ?? error}`)
      return undefined
    }
  }

  /** Read the tracker without letting an activity bug break the HTTP edge. */
  #activityJobs(sessionIds) {
    try {
      const fn = this.activity?.jobsInSessionIds
      if (typeof fn !== 'function') return []
      const value = fn.call(this.activity, sessionIds)
      return Array.isArray(value) ? value : []
    } catch (error) {
      this.logger.debug?.('activity jobs failed: ' + (error?.message ?? error))
      return []
    }
  }

  /**
   * Advertised public base URLs.
   *
   * Order matters: an explicit `publicUrl` wins, then the names from
   * `certDomains`, then the enumerated addresses. A DDNS name belongs ahead of
   * the IPs because it is the one URL that keeps working after the ISP
   * renumbers the IPv6 underneath it — advertising the address instead would
   * hand the phone a URL that expires with the lease.
   * @returns {string[]}
   */
  #publicUrls() {
    const urls = []
    const configured = normalizeOrigin(this.config.publicUrl ?? '')
    if (configured !== '') urls.push(configured)
    if (this.publicPort > 0) {
      // A wildcard is a coverage statement about DNS, not a dialable host.
      for (const name of Array.isArray(this.effectiveConfig().certDomains) ? this.effectiveConfig().certDomains : []) {
        if (name.startsWith('*.')) continue
        const url = `https://${name}:${this.publicPort}`
        if (!urls.includes(url)) urls.push(url)
      }
    }
    if (this.publicPort > 0) {
      const addresses = preferStable(enumerateAddresses().public, this.advertisedPublic)
      this.advertisedPublic = addresses
      for (const address of addresses) {
        const url = `https://${formatHost(address)}:${this.publicPort}`
        if (!urls.includes(url)) urls.push(url)
      }
    }
    return urls
  }

  /** Advertised LAN base URLs: plain HTTP only (no certificate), private addresses only. */
  #lanUrls() {
    if (this.lanPort <= 0) return []
    const urls = []
    for (const address of enumerateAddresses().lan) {
      const url = `http://${formatHost(address)}:${this.lanPort}`
      if (!urls.includes(url)) urls.push(url)
    }
    return urls
  }

  /**
   * URLs embedded in the pairing QR: LAN plain-HTTP first (same-network phones
   * need no certificate and no token), public HTTPS as the fallback.
   */
  #pairingUrls() {
    return [...this.#lanUrls(), ...this.#publicUrls()]
  }

  #fingerprint() {
    return typeof this.tls?.fingerprint === 'string' ? this.tls.fingerprint : ''
  }

  /**
   * Base64url DER of the public-edge certificate (empty when TLS is disabled).
   *
   * The public pairing QR embeds it so the APK can pin the exact certificate:
   * a self-signed gateway is trustworthy to the phone without anything being
   * installed into the system trust store.
   */
  #certificate() {
    return certificateBase64Url(this.tls?.cert ?? '') ?? ''
  }

  // -------------------------------------------------------------- /v1 routes

  hHealth({ res, verdict }) {
    const config = this.effectiveConfig()
    const body = {
      ok: true,
      name: config.name ?? 'dsh-gateway',
      v: PROTOCOL_VERSION,
      dsh: DSH_VERSION,
      lan: this.lanPort > 0,
      paired: verdict?.device !== null && verdict?.device !== undefined,
      dshConnected: Boolean(this.dsh?.connected),
      public: this.publicPort > 0,
      uptimeMs: Date.now() - this.startedAt,
      ports: { lan: this.lanPort, public: this.publicPort },
      // 老 APK 忽略未知字段；新 APK 用它判断公网边是否强制双向证书。
      mtls: {
        required: this.publicPort > 0,
        caFingerprint: this.pki?.caFingerprint?.() ?? '',
      },
    }
    if (typeof config.publicUrl === 'string' && config.publicUrl !== '') {
      body.publicUrl = normalizeOrigin(config.publicUrl)
    }
    writeJson(res, 200, body)
  }

  // ---------------------------------------------------------- /v1/pki routes

  /** PKI 未就绪时统一 503（契约 §5.1 的降级语义）。 */
  #requirePki() {
    if (this.pki === null || typeof this.pki?.caCertificate !== 'function') {
      throw new HttpError(503, 'dsh_unavailable', 'the client certificate PKI is not available')
    }
    return this.pki
  }

  /**
   * 领证只在 LAN 边可达：先判边（公网边一律 403，即使带 token，A4），
   * 再由 guard 的 ClientCertificate 规则兜底。
   */
  #assertLanEdge(verdict, req) {
    const localPort = Number(req?.socket?.localPort)
    const onPublicPort = this.publicPort > 0 && localPort === this.publicPort
    if (verdict?.kind === 'public' || onPublicPort) {
      throw new HttpError(403, 'forbidden_source', 'client certificates are issued on the LAN port only')
    }
  }

  /**
   * GET /v1/pki/* 的内存限流：每源 IP 20 次/分钟、全局 60 次/分钟。
   * 超出抛 429 rate_limited（契约 §5.1）。
   */
  #assertPkiRate(remoteAddress) {
    const now = Date.now()
    const windowMs = 60_000
    const address = typeof remoteAddress === 'string' && remoteAddress !== '' ? remoteAddress : 'unknown'
    const perIp = (this.pkiRate.byIp.get(address) ?? []).filter((stamp) => now - stamp < windowMs)
    const global = this.pkiRate.global.filter((stamp) => now - stamp < windowMs)
    if (perIp.length >= PKI_RATE_PER_MINUTE_IP || global.length >= PKI_RATE_PER_MINUTE_GLOBAL) {
      this.pkiRate.byIp.set(address, perIp)
      this.pkiRate.global = global
      throw new HttpError(429, 'rate_limited', 'too many certificate requests; try again later')
    }
    perIp.push(now)
    global.push(now)
    this.pkiRate.byIp.set(address, perIp)
    this.pkiRate.global = global
    if (this.pkiRate.byIp.size > 256) {
      for (const [ip, stamps] of this.pkiRate.byIp) {
        if (stamps.length === 0 || now - stamps[stamps.length - 1] >= windowMs) this.pkiRate.byIp.delete(ip)
      }
    }
  }

  /** GET /v1/pki/ca（仅 LAN 边）：下载 CA 证书与指纹。 */
  hPkiCa({ res, req, verdict }) {
    this.#assertLanEdge(verdict, req)
    this.#assertPkiRate(req?.socket?.remoteAddress)
    const pki = this.#requirePki()
    const fingerprint = pki.caFingerprint()
    writeJson(res, 200, {
      ok: true,
      ca: {
        certificate: pki.caCertificate(),
        fingerprint,
        fingerprintPretty: formatFingerprint(fingerprint),
      },
    })
  }

  /** POST /v1/pki/enroll（仅 LAN 边）：CSR 领证。 */
  async hPkiEnroll({ req, res, verdict }) {
    this.#assertLanEdge(verdict, req)
    this.#assertPkiRate(req?.socket?.remoteAddress)
    const pki = this.#requirePki()
    const body = await readJsonBody(req, BODY_LIMIT)
    const issued = await pki.issueFromCsr({
      csr: body.csr,
      deviceId: body.deviceId,
      deviceName: body.deviceName ?? body.name,
    })
    writeJson(res, 200, {
      ok: true,
      certificate: issued.certificate,
      caCertificate: issued.caCertificate,
      caFingerprint: issued.caFingerprint,
      caFingerprintPretty: formatFingerprint(issued.caFingerprint),
      serial: issued.serial,
      notAfter: issued.notAfter,
      deviceId: issued.deviceId,
      name: issued.name,
    })
  }

  // -------------------------------------------------------------- panel mTLS

  /** 面板快照的 mTLS 摘要（契约 §5.2）。 */
  #mtlsState() {
    const fingerprint = this.pki?.caFingerprint?.() ?? ''
    const certificates = this.pki?.list?.() ?? []
    return {
      enforced: this.publicPort > 0,
      caFingerprint: fingerprint,
      caFingerprintPretty: formatFingerprint(fingerprint),
      certificateCount: certificates.length,
      revokedCount: certificates.filter((entry) => entry?.revokedAt !== null && entry?.revokedAt !== undefined).length,
    }
  }

  async hPair({ req, res }) {
    if (this.auth === null || typeof this.auth?.pair !== 'function') {
      throw new HttpError(503, 'dsh_unavailable', 'pairing is unavailable')
    }
    const body = await readJsonBody(req, BODY_LIMIT)
    const result = await this.auth.pair({
      code: body.code,
      deviceName: body.deviceName ?? body.name,
      deviceId: body.deviceId,
      remoteAddress: req?.socket?.remoteAddress,
    })
    writeJson(res, 200, {
      ok: true,
      deviceToken: result.deviceToken,
      deviceId: result.deviceId,
      expiresAt: result.expiresAt ?? null,
    })
  }

  hWorkspaces({ res }) {
    let workspaces = this.#hubCall('getWorkspaces') ?? []
    if (!Array.isArray(workspaces)) workspaces = []
    writeJson(res, 200, { ok: true, workspaces })
  }

  async hSessionsList({ res, url }) {
    const workspaceId = url.searchParams.get('workspaceId') ?? ''
    const includeSubagents = url.searchParams.get('includeSubagents') === '1'
    let sessions = null
    if (this.dsh !== null && this.dsh?.connected !== false) {
      try {
        const value = await this.dsh.call('session/list', { _request: {} })
        const items = Array.isArray(value?.items) ? value.items : Array.isArray(value) ? value : []
        sessions = items
        // session/list 只带 summary 投影 hints；不能让它整块覆盖 hub 里由
        // session/projections 补种的完整投影（todos / timeline 等）。
        this.#hubCall('applySessions', [items, { projectionHints: true }])
      } catch (error) {
        this.logger.warn?.(`session/list failed: ${error?.code ?? error?.message ?? error}`)
      }
    }
    if (sessions === null) {
      sessions = this.#hubCall('getSessions') ?? []
      if (!Array.isArray(sessions)) sessions = []
    }
    if (workspaceId !== '') {
      // DSH `SessionSummary` has no `workspaceId`; membership lives in the
      // `workspace/follow` cache as `workspace.sessionIds`.
      let memberIds = null
      try {
        const workspaces = this.#hubCall('getWorkspaces') ?? []
        const match = Array.isArray(workspaces)
          ? workspaces.find((workspace) => workspace !== null && typeof workspace === 'object'
            && (workspace.workspaceId ?? workspace.id) === workspaceId)
          : undefined
        if (match !== undefined) {
          memberIds = new Set(Array.isArray(match.sessionIds) ? match.sessionIds : [])
        }
      } catch (error) {
        this.logger.debug?.(`workspace lookup failed: ${error?.message ?? error}`)
      }
      // Unknown workspace → empty list (APK contract, no 404).
      sessions = memberIds === null
        ? []
        : sessions.filter((session) => session !== null && typeof session === 'object' && memberIds.has(session.sessionId))
    }
    // Subagent sessions cannot be followed through `/v1/stream`
    // (`session/agent-busy`), so they are hidden unless explicitly requested.
    if (!includeSubagents) {
      sessions = sessions.filter((session) => !(session !== null && typeof session === 'object'
        && typeof session.parentSessionId === 'string' && session.parentSessionId !== ''))
    }
    writeJson(res, 200, { ok: true, sessions })
  }

  async hSessionsCreate({ req, res }) {
    const body = await readJsonBody(req, BODY_LIMIT)
    const args = {}
    if (typeof body.workspaceId === 'string' && body.workspaceId.trim() !== '') args.workspaceId = body.workspaceId.trim()
    if (typeof body.cwd === 'string' && body.cwd.trim() !== '') args.cwd = body.cwd.trim()
    if (args.workspaceId !== undefined && args.cwd !== undefined) {
      throw new HttpError(400, 'invalid_request', 'workspaceId and cwd are mutually exclusive')
    }
    if (typeof body.sessionId === 'string' && body.sessionId.trim() !== '') args.sessionId = body.sessionId.trim()
    if (typeof body.agentPreset === 'string' && body.agentPreset.trim() !== '') args.agentPreset = body.agentPreset.trim()
    const value = await this.#dsh().call('session/create', { request: args })
    const sessionId = typeof value?.sessionId === 'string' && value.sessionId !== ''
      ? value.sessionId
      : typeof args.sessionId === 'string'
        ? args.sessionId
        : ''
    if (sessionId === '') throw new HttpError(502, 'dsh_error', 'DSH did not return a sessionId')
    const response = { ok: true, sessionId }
    if (typeof value?.agentPreset === 'string') response.agentPreset = value.agentPreset
    writeJson(res, 200, response)
  }

  async hSessionState({ res, params }) {
    const sessionId = decodeSegment(params[0])
    const value = await this.#dsh().call('session/state', { request: { sessionId } })
    const state = value !== null && typeof value === 'object' ? value : {}
    // DSH models `pendingInput` as an array ('approval'|'question'|'other');
    // the APK contract exposes a boolean summary plus the raw state.
    const pendingInput = Array.isArray(state.pendingInput)
      ? state.pendingInput.length > 0
      : Boolean(state.pendingInput)
    writeJson(res, 200, {
      ok: true,
      sessionId,
      running: Boolean(state.running),
      pendingInput,
      state,
    })
  }

  async hMessagesList({ res, url, params }) {
    const sessionId = decodeSegment(params[0])
    const beforeSeq = intParam(url.searchParams.get('beforeSeq'), null, 1)
    const limit = intParam(url.searchParams.get('limit'), DEFAULT_MESSAGE_LIMIT, 1, MAX_MESSAGE_LIMIT)
    const includeRaw = url.searchParams.get('raw') === '1'
    // 子代理会话要带 parent + mode 才会切到 DSH 的 subagent 地址（见契约 §5.1）。
    const address = messageAddressOf(sessionId, url)
    let page
    let history = []
    try {
      const args = { address, maxMessages: limit }
      if (beforeSeq !== null) args.beforeSeq = beforeSeq
      page = await this.#dsh().call('session/events', { request: args })
      const records = Array.isArray(page?.records) ? page.records : []
      for (const record of records) {
        const message = recordToMessage(record)
        if (message === null) continue
        history.push(includeRaw ? { ...message, raw: record?.event ?? record } : message)
      }
    } catch (error) {
      if (error instanceof HttpError) throw error
      // Cold history is also cached in the hub for the sessions being followed;
      // serving that cache keeps a phone useful while DSH reconnects.
      const cached = this.#messagesFromCache(sessionId, beforeSeq, limit)
      if (cached.messages.length > 0) {
        this.logger.warn?.(`session/events failed (${error?.code ?? error?.message ?? error}); serving hub cache`)
        writeJson(res, 200, { ok: true, messages: cached.messages, cursor: cached.cursor, hasMore: cached.hasMore })
        return
      }
      throw error
    }
    // Merge the live hub cache (messages may already exist there before the
    // session log is flushed); history wins on duplicate seq.
    const merged = new Map()
    for (const message of history) merged.set(message.seq, message)
    const cached = this.#messagesFromCache(sessionId, beforeSeq, MAX_MESSAGE_LIMIT)
    for (const message of cached.messages) {
      if (!merged.has(message.seq)) merged.set(message.seq, message)
    }
    const all = [...merged.values()].sort((left, right) => left.seq - right.seq)
    const hasMore = Boolean(page?.hasMore) || all.length > limit
    const messages = all.length > limit ? all.slice(all.length - limit) : all
    const lastSeq = messages.length > 0 ? messages[messages.length - 1].seq : 0
    const cursor = Number.isFinite(page?.cursor) ? Math.trunc(page.cursor) : lastSeq
    writeJson(res, 200, { ok: true, messages, cursor, hasMore })
  }

  /**
   * `GET /v1/sessions/{id}/attachments/{attachmentId}?mediaType=…&width=…&height=…&bytes=…&name=…`
   *
   * Streams one stored conversation image back to the device on demand, without
   * copying it anywhere: the DSH `session/attachment` call needs the complete
   * `ImageAttachmentRef` (id + media type + byte length + dimensions), which the
   * client already got in `message.images`.
   */
  async hAttachment({ res, url, params }) {
    const sessionId = decodeSegment(params[0])
    const attachmentId = decodeSegment(params[1])
    if (!ATTACHMENT_ID_PATTERN.test(attachmentId)) {
      throw new HttpError(400, 'invalid_request', 'malformed attachment id')
    }
    const mediaType = String(url.searchParams.get('mediaType') ?? '')
    if (!IMAGE_MEDIA_TYPE_PATTERN.test(mediaType)) {
      throw new HttpError(400, 'invalid_request', 'mediaType is required')
    }
    const width = intParam(url.searchParams.get('width'), null, 1)
    const height = intParam(url.searchParams.get('height'), null, 1)
    const bytes = intParam(url.searchParams.get('bytes'), null, 1)
    if (width === null || height === null || bytes === null) {
      throw new HttpError(400, 'invalid_request', 'width, height and bytes are required')
    }
    const attachment = { attachmentId, mediaType, width, height, bytes }
    const name = cleanName(url.searchParams.get('name') ?? '', '')
    if (name !== '') attachment.name = name
    const value = await this.#dsh().call('session/attachment', { request: { sessionId, attachment } })
    const data = typeof value?.data === 'string' ? value.data : ''
    if (data === '') throw new HttpError(502, 'dsh_error', 'the DSH returned no image bytes')
    const buffer = Buffer.from(data, 'base64')
    if (buffer.byteLength === 0) throw new HttpError(502, 'dsh_error', 'the DSH returned an empty image')
    if (buffer.byteLength > MAX_PREVIEW_BYTES) {
      throw new HttpError(413, 'too_large', 'the image is too large to preview')
    }
    writeBinary(res, 200, buffer, mediaType)
  }

  /**
   * `GET /v1/sessions/{id}/image?path=<absolute file path, or cwd-relative>`
   *
   * Previews one image file that lives on the PC (the path a Markdown image
   * points at). Only image extensions are served, only through the host's
   * authenticated file route, and nothing is stored on the gateway or device.
   */
  async hSessionImage({ res, url, params }) {
    const sessionId = decodeSegment(params[0])
    const raw = String(url.searchParams.get('path') ?? '').trim()
    if (raw === '') throw new HttpError(400, 'invalid_request', 'path is required')
    if (raw.includes('\0')) throw new HttpError(400, 'invalid_request', 'malformed path')
    const cwd = this.#sessionCwd(sessionId)
    if (!isAbsolute(raw) && cwd === '') {
      throw new HttpError(400, 'invalid_request', 'a relative path needs a known session directory')
    }
    const absolute = isAbsolute(raw) ? raw : resolve(cwd, raw)
    const contentType = PREVIEW_IMAGE_TYPES.get(extname(absolute).toLowerCase())
    if (contentType === undefined) {
      throw new HttpError(415, 'unsupported_type', 'only image files can be previewed')
    }
    const file = await this.#dsh().readFile(absolute, { maxBytes: MAX_PREVIEW_BYTES })
    writeBinary(res, 200, file.bytes, contentType)
  }

  /**
   * `POST /v1/sessions/{id}/messages`
   *
   * Body: `{text?, mode?, files?: [receiptId | {receiptId}]}`. `files` are the
   * receipts minted by the upload route **for this same session**; the DSH
   * prompt cites them as `{type:'file', receiptId}` content parts and the host
   * resolves them back into the stored attachments (uploaded images become
   * image parts). Either `text` or at least one file is required.
   */
  async hMessagesSend({ req, res, params }) {
    const sessionId = decodeSegment(params[0])
    const body = await readJsonBody(req, BODY_LIMIT)
    const text = typeof body.text === 'string' ? body.text : ''
    const receiptIds = receiptIdsOf(body.files ?? body.attachments)
    if (text.trim() === '' && receiptIds.length === 0) {
      throw new HttpError(400, 'invalid_request', 'text or files are required')
    }
    const mode = body.mode === 'steer' ? 'steer' : 'queue'
    // Strict DSH codec: only whitelisted fields; text blocks must be non-empty.
    const content = []
    if (text.trim() !== '') content.push({ type: 'text', text })
    for (const receiptId of receiptIds) content.push({ type: 'file', receiptId })
    const args = { requestId: uuid(), sessionId, mode, content }
    const value = await this.#dsh().call('session/prompt', { request: args })
    writeJson(res, 200, { ok: true, sessionId, accepted: value?.accepted !== false })
  }

  /**
   * `POST /v1/sessions/{id}/files?name=<filename>[&mediaType=image/png]`
   *
   * Raw bytes (`content-type: application/octet-stream`) are handed straight to
   * the host's staged-upload route; the gateway stores nothing itself. The
   * returned receipt can be cited once by `POST /v1/sessions/{id}/messages`.
   */
  async hFileUpload({ req, res, url, params }) {
    const sessionId = decodeSegment(params[0])
    const contentType = String(req.headers?.['content-type'] ?? '')
      .split(';', 1)[0].trim().toLowerCase()
    if (contentType !== 'application/octet-stream') {
      throw new HttpError(415, 'unsupported_type', 'content-type must be application/octet-stream')
    }
    const declared = intParam(req.headers?.['content-length'], 0, 0)
    if (declared > MAX_UPLOAD_BYTES) {
      throw new HttpError(413, 'payload_too_large', 'the file is too large for the gateway')
    }
    const name = cleanName(url.searchParams.get('name') ?? '', '')
    const mediaType = String(url.searchParams.get('mediaType') ?? '').trim().toLowerCase()
    if (mediaType !== '' && !IMAGE_MEDIA_TYPE_PATTERN.test(mediaType)) {
      throw new HttpError(400, 'invalid_request', 'malformed mediaType')
    }
    const bytes = await readRawBody(req, MAX_UPLOAD_BYTES)
    if (bytes.byteLength === 0) {
      throw new HttpError(400, 'invalid_request', 'the uploaded file is empty')
    }
    const value = await this.#dsh().uploadFile(sessionId, { bytes, name, mediaType })
    writeJson(res, 200, {
      ok: true,
      sessionId,
      receiptId: value?.receiptId ?? '',
      file: value?.file ?? null,
      image: value?.image ?? null,
    })
  }

  async hSessionInterrupt({ res, params }) {
    const sessionId = decodeSegment(params[0])
    await this.#dsh().call('session/cancel', { request: { sessionId } })
    writeJson(res, 200, { ok: true })
  }

  async hSessionModel({ req, res, params }) {
    const sessionId = decodeSegment(params[0])
    const body = await readJsonBody(req, BODY_LIMIT)
    if (typeof body.provider !== 'string' || body.provider.trim() === '') {
      throw new HttpError(400, 'invalid_request', 'provider is required')
    }
    if (typeof body.model !== 'string' || body.model.trim() === '') {
      throw new HttpError(400, 'invalid_request', 'model is required')
    }
    const args = { sessionId, provider: body.provider.trim(), model: body.model.trim() }
    if (typeof body.reasoningEffort === 'string' && body.reasoningEffort.trim() !== '') {
      args.reasoningEffort = body.reasoningEffort.trim()
    }
    await this.#dsh().call('session/selectModel', { request: args })
    writeJson(res, 200, { ok: true })
  }

  async hModels({ res }) {
    let value
    try {
      // DSH 0.2.3-alpha.3 把模型目录从 Session 命名空间迁到 models/*。
      value = await this.#dsh().call('models/catalog', {})
    } catch (error) {
      // 老宿主没有 models/catalog（404 not_found）时仍走旧的 Session 投影。
      if (error?.code !== 'not_found') throw error
      value = await this.#dsh().call('session/modelCatalog', {})
    }
    writeJson(res, 200, { ok: true, catalog: value ?? null })
  }

  async hPermissions({ res }) {
    const catalog = await this.#permissionCatalog()
    writeJson(res, 200, { ok: true, catalog })
  }

  /**
   * GET /v1/translate/providers — anonymous translation discovery.
   *
   * Answered from config alone: no network, no DSH call, so the client can
   * render its translation controls even while the DSH link is still coming up.
   */
  hTranslateProviders({ res }) {
    const translate = this.#translate()
    writeJson(res, 200, { ok: true, ...translate.providers() })
  }

  /**
   * POST /v1/translate — translate one thinking-chain chunk.
   *
   * Input limits are enforced here (400 / 413) so a bad request never reaches
   * the network; the service maps provider/timeout/concurrency failures to
   * 502 / 504 / 503 / 429 and the shared error envelope writes them.
   */
  async hTranslate({ req, res }) {
    const translate = this.#translate()
    const body = await readJsonBody(req, BODY_LIMIT)
    const text = body.text
    if (typeof text !== 'string' || text.trim() === '') {
      throw new HttpError(400, 'invalid_request', 'text is required')
    }
    const target = normalizeTarget(body.targetLanguage)
    if (target === null) {
      throw new HttpError(400, 'invalid_request', 'targetLanguage must be one of: ' + TRANSLATE_TARGETS.join(', '))
    }
    const maxTextChars = translate.maxTextChars
    if (text.length > maxTextChars) {
      throw new HttpError(413, 'text_too_long', 'text must be at most ' + maxTextChars + ' UTF-16 code units')
    }
    let provider
    if (body.provider !== undefined) {
      const normalized = normalizeProvider(body.provider)
      if (normalized === null) {
        throw new HttpError(400, 'invalid_request', 'provider must be bing or google')
      }
      provider = normalized
    }
    const result = await translate.translate({
      text,
      targetLanguage: target,
      provider,
      sourceLanguage: body.sourceLanguage,
    })
    writeJson(res, 200, { ok: true, ...result })
  }

  /** The translation service, or the mapped 503 when this wiring has none. */
  #translate() {
    if (this.translate === null || this.translate === undefined || typeof this.translate.translate !== 'function') {
      throw new HttpError(503, 'translation_unavailable', 'translation is unavailable')
    }
    return this.translate
  }

  /**
   * Read `permissionPresets/catalog`.
   *
   * The catalog is the only source of truth for the selectable presets (there
   * is no cache to fall back to), so any DSH failure answers
   * `502 dsh_unavailable` and the client simply retries once the link is back.
   */
  async #permissionCatalog() {
    try {
      const value = await this.#dsh().call('permissionPresets/catalog', {})
      return value !== null && typeof value === 'object' ? value : null
    } catch (error) {
      this.logger.warn?.(`permissionPresets/catalog failed: ${error?.code ?? error?.message ?? error}`)
      throw new HttpError(502, 'dsh_unavailable', 'the DSH permission catalog is unavailable')
    }
  }

  /**
   * Switch one session's permission preset.
   *
   * The preset is validated against the live catalog *before* the slash
   * command runs, so a typo never reaches DSH's command dispatcher. A
   * `result.kind === 'error'` answer is a rejection of the change itself
   * (400 `permission_rejected`), not a transport failure.
   */
  async hSessionPermission({ req, res, params }) {
    const sessionId = decodeSegment(params[0])
    const body = await readJsonBody(req, BODY_LIMIT)
    const preset = body.preset
    if (typeof preset !== 'string' || !PRESET_VALUE_PATTERN.test(preset)) {
      throw new HttpError(400, 'invalid_request', 'preset is required and must match [a-z0-9-]+')
    }
    const available = catalogPresetValues(await this.#permissionCatalog())
    if (!available.includes(preset)) {
      throw new HttpError(400, 'invalid_request', available.length === 0
        ? `unknown preset ${JSON.stringify(preset)} (no presets are available)`
        : `unknown preset ${JSON.stringify(preset)} (available: ${available.join(', ')})`)
    }
    // Strict DSH codec: flat wire args, `submittedAttachments` must be present.
    let value
    try {
      value = await this.#dsh().call('commands/execute', {
        agentId: sessionId,
        line: `/permission ${preset}`,
        submittedAttachments: [],
      })
    } catch (error) {
      this.logger.warn?.(`commands/execute failed: ${error?.code ?? error?.message ?? error}`)
      throw new HttpError(502, 'dsh_unavailable', 'DSH could not run the permission command')
    }
    const result = value !== null && typeof value === 'object'
      && value.result !== null && typeof value.result === 'object'
      ? value.result
      : {}
    const text = typeof result.text === 'string' ? result.text : ''
    if (result.kind === 'error') {
      throw new HttpError(400, 'permission_rejected', text !== '' ? text : 'DSH rejected the permission change')
    }
    writeJson(res, 200, {
      ok: true,
      sessionId,
      preset,
      result: { kind: typeof result.kind === 'string' ? result.kind : 'success', text },
    })
  }

  /**
   * Toggle one session's agent-team mode.
   *
   * The switch is a strict flat DSH call (`agentTeams/setEnabled`) that answers
   * nothing: success is "the host did not reject it", so the body echoes the
   * requested state rather than a host value. Any failure is a 502 because the
   * link may be down; the device retries once it is back.
   */
  async hSessionTeam({ req, res, params }) {
    const sessionId = decodeSegment(params[0])
    const body = await readJsonBody(req, BODY_LIMIT)
    if (typeof body.enabled !== 'boolean') {
      throw new HttpError(400, 'invalid_request', 'enabled must be a boolean')
    }
    const enabled = body.enabled
    try {
      await this.#dsh().call('agentTeams/setEnabled', { agentId: sessionId, enabled })
    } catch (error) {
      this.logger.warn?.('agentTeams/setEnabled failed: ' + (error?.code ?? error?.message ?? error))
      throw new HttpError(502, 'dsh_unavailable', 'DSH could not save the team mode')
    }
    writeJson(res, 200, { ok: true, sessionId, enabled })
  }

  /**
   * POST /v1/sessions/{id}/goal
   *
   * 会话目标的写操作（编辑 / 暂停 / 恢复 / 清除）。目标本体是会话投影，网关
   * 不缓存，所以每次先用 `goals/get` 读当前 `{id, revision}`，再把这个 ref
   * 原样传给 `goals/<action>`（wire args 是扁平的，没有 `request` 外壳，
   * 只有 edit 自己有一个 `request:{objective}` 参数）。
   *
   * 返回的 GoalView 只是给 APK 做乐观更新用：真正的新状态由 DSH 的
   * `goal/change` → 投影增量 → 网关 `session.updated` 推送。`clear` 之后
   * 没有目标可回显，`goal` 固定为 `null`。
   *
   * 错误分两类：传输层（`transport_error` / `timeout` / `aborted` / 宿主没有
   * 这个端点）→ 502 `dsh_unavailable`，客户端稍后重试；宿主语义拒绝（ref
   * 过期、对已完成目标 resume 等）→ 400 `goal_rejected`，message 用宿主原文。
   */
  async hSessionGoal({ req, res, params }) {
    const sessionId = decodeSegment(params[0])
    const body = await readJsonBody(req, BODY_LIMIT)
    const action = body.action
    if (typeof action !== 'string' || !GOAL_ACTIONS.has(action)) {
      throw new HttpError(400, 'invalid_request', 'action must be one of: edit, pause, resume, clear')
    }
    let objective
    if (action === 'edit') {
      if (typeof body.objective !== 'string' || body.objective.trim() === '') {
        throw new HttpError(400, 'invalid_request', 'objective is required for edit')
      }
      objective = body.objective.trim()
    }
    const current = await this.#goalCall('goals/get', { agentId: sessionId })
    if (current === null || typeof current !== 'object') {
      throw new HttpError(409, 'no_goal', 'no current goal to mutate')
    }
    const ref = { id: current.id, revision: current.revision }
    let goal = null
    if (action === 'edit') {
      goal = await this.#goalCall('goals/edit', { agentId: sessionId, ref, request: { objective } })
    } else if (action === 'pause') {
      goal = await this.#goalCall('goals/pause', { agentId: sessionId, ref })
    } else if (action === 'resume') {
      goal = await this.#goalCall('goals/resume', { agentId: sessionId, ref })
    } else {
      // clear 的返回值是墓碑 GoalRef，不是 GoalView；对客户端而言目标已经没了。
      await this.#goalCall('goals/clear', { agentId: sessionId, ref })
      goal = null
    }
    writeJson(res, 200, { ok: true, sessionId, goal: isRecord(goal) ? goal : null })
  }

  /**
   * 调一个 `goals/*` 方法，并把 DSH 错误映射成 `/v1` 信封。
   *
   * `#dsh()` 自己抛的 HttpError（链路尚未就绪）原样向上走；`DshCallError`
   * 才需要在这里分类。
   *
   * @param {string} method - `goals/get` 等。
   * @param {object} args - 扁平的 wire args。
   * @returns {Promise<unknown>}
   */
  async #goalCall(method, args) {
    try {
      return await this.#dsh().call(method, args)
    } catch (error) {
      if (error instanceof HttpError) throw error
      const code = String(error?.code ?? '')
      this.logger.warn?.(`${method} failed: ${code || error?.name || error}`)
      // 老宿主没有 goals/*：/api/<method> 404 → dsh.js 报 not_found + HTTP 404。
      const missingEndpoint = code === 'not_found' && /^HTTP 404\b/.test(String(error?.message ?? ''))
      if (GOAL_UNAVAILABLE_CODES.has(code) || missingEndpoint) {
        throw new HttpError(502, 'dsh_unavailable', 'the DSH goal service is unavailable')
      }
      const message = typeof error?.message === 'string' && error.message !== ''
        ? error.message
        : 'the DSH rejected the goal change'
      throw new HttpError(400, 'goal_rejected', message)
    }
  }

  /**
   * GET /v1/sessions/{id}/activity
   *
   * 团队协作面板的数据源：根会话的 agentTeam 投影 + 子智能体会话树
   * （parentSessionId BFS，depth 从 1 起）+ 树内后台任务。
   *
   * 数据全部来自 hub 缓存与 {@link import('./activity.js').ActivityTracker} 的
   * 内存追踪，不调用 DSH：面板打开期间每 2s 轮询一次，不能让手机把 PC 的
   * 回环 RPC 打爆。未知会话 404 not_found。
   */
  hSessionActivity({ res, params }) {
    const rootId = decodeSegment(params[0])
    const sessions = this.#hubCall('getSessions') ?? []
    const tree = activityTreeOf(Array.isArray(sessions) ? sessions : [], rootId)
    if (tree.root === null) throw new HttpError(404, 'not_found', 'unknown session')

    const subagents = tree.nodes
      .map((node) => {
        const childId = textOf(node.summary.sessionId)
        const parentId = textOf(node.summary.parentSessionId)
        return activitySubagentOf(node.summary, node.depth, activitySubagentModeOf(tree.byId.get(parentId), childId))
      })
      .filter((entry) => entry.id !== '')
      .sort((left, right) => {
        if (left.running !== right.running) return left.running ? -1 : 1
        return (right.updatedAt ?? 0) - (left.updatedAt ?? 0)
      })
      .slice(0, ACTIVITY_SUBAGENT_LIMIT)

    // job 的 owner 可以是树里任意会话，不只是被截断的前 50 个子代理。
    const treeIds = new Set([rootId])
    for (const node of tree.nodes) {
      const id = textOf(node.summary.sessionId)
      if (id !== '') treeIds.add(id)
    }
    const jobs = this.#activityJobs(treeIds)
      .map((job) => activityJobOf(job, rootId))
      .sort((left, right) => {
        const leftRunning = left.finishedAt === null
        const rightRunning = right.finishedAt === null
        if (leftRunning !== rightRunning) return leftRunning ? -1 : 1
        return right.startedAt - left.startedAt
      })
      .slice(0, ACTIVITY_JOB_LIMIT)

    writeJson(res, 200, {
      ok: true,
      sessionId: rootId,
      updatedAt: numOf(tree.root.updatedAt) ?? 0,
      team: activityTeamOf(tree.root),
      subagents,
      jobs,
    })
  }

  hInterventions({ res, url }) {
    const status = url.searchParams.get('status') ?? 'pending'
    let interventions = this.#hubCall('listInterventions', [status]) ?? []
    if (!Array.isArray(interventions)) interventions = []
    writeJson(res, 200, {
      ok: true,
      interventions: interventions.map((entry) => this.#publicIntervention(entry)).filter(Boolean),
    })
  }

  async hInterventionAnswer({ req, res, params }) {
    const eventId = decodeSegment(params[0])
    // Resolve the pending intervention first: an unknown/settled event id is a
    // 404/409 whatever the body looks like.
    const pending = this.#hubCall('getIntervention', [eventId])
    if (pending === null || pending === undefined) {
      throw new HttpError(404, 'not_found', 'intervention is unknown or already settled')
    }
    if (typeof pending === 'object' && pending.status !== undefined && pending.status !== 'pending') {
      throw new HttpError(409, 'already_resolved', 'the intervention was handled on another device')
    }
    const body = await readJsonBody(req, BODY_LIMIT)
    const rawValue = body.value !== undefined ? body.value : body.outcome
    if (rawValue === undefined) throw new HttpError(400, 'invalid_request', 'value is required')
    const kind = typeof pending?.kind === 'string' ? pending.kind : ''
    const value = normalizeAnswerValue(kind, rawValue)
    const dsh = this.#dsh()
    const clientId = typeof dsh.eventsClientId === 'string' ? dsh.eventsClientId : ''
    if (clientId === '') throw new HttpError(503, 'dsh_unavailable', 'the DSH event client is not ready')
    const outcome = { kind: 'result', value }
    try {
      if (typeof dsh.answerIntervention === 'function') {
        await dsh.answerIntervention({ clientId, eventId, outcome })
      } else {
        await dsh.call('$events/result', { clientId, eventId, outcome })
      }
    } catch (error) {
      const mapped = this.#mapDshError(error)
      if (mapped?.code === 'already_resolved') {
        this.#hubCall('removeIntervention', [eventId, value, 'other'])
        throw new HttpError(409, 'already_resolved', 'the intervention was handled on another device')
      }
      throw error
    }
    this.#hubCall('removeIntervention', [eventId, value, 'this'])
    writeJson(res, 200, { ok: true })
  }

  hEvents({ res, url }) {
    const sinceSeq = intParam(url.searchParams.get('sinceSeq'), 0, 0) ?? 0
    const topicsParam = url.searchParams.get('topics')
    const topics = typeof topicsParam === 'string' && topicsParam.trim() !== ''
      ? topicsParam.split(',').map((topic) => topic.trim()).filter((topic) => topic !== '')
      : ['global']
    const result = this.#hubCall('eventsSince', [sinceSeq, topics]) ?? { events: [], gap: false }
    const events = Array.isArray(result?.events) ? result.events : []
    writeJson(res, 200, {
      ok: true,
      seq: typeof this.hub?.seq === 'number' ? this.hub.seq : 0,
      gap: Boolean(result?.gap),
      events,
    })
  }

  /** Work directory of one known session ('' when the hub has no summary yet). */
  #sessionCwd(sessionId) {
    const sessions = this.#hubCall('getSessions') ?? []
    if (!Array.isArray(sessions)) return ''
    for (const summary of sessions) {
      if (summary === null || typeof summary !== 'object' || summary.sessionId !== sessionId) continue
      if (typeof summary.cwd === 'string' && summary.cwd !== '') return summary.cwd
      // `session/control` baselines carry the directory in the projection values.
      const values = summary.projections?.values
      if (values !== null && typeof values === 'object') {
        if (typeof values.workingDirectory === 'string' && values.workingDirectory !== '') return values.workingDirectory
        if (typeof values.cwd === 'string' && values.cwd !== '') return values.cwd
      }
    }
    return ''
  }

  /** Cached fallback for the messages route. */
  #messagesFromCache(sessionId, beforeSeq, limit) {
    let cached = this.#hubCall('getMessages', [sessionId]) ?? []
    if (!Array.isArray(cached)) cached = []
    const messages = []
    for (const item of cached) {
      const message = hubCachedMessage(item)
      if (message === null) continue
      if (beforeSeq !== null && message.seq >= beforeSeq) continue
      messages.push(message)
    }
    messages.sort((left, right) => left.seq - right.seq)
    const hasMore = messages.length > limit
    const page = hasMore ? messages.slice(messages.length - limit) : messages
    const cursor = page.length > 0 ? page[page.length - 1].seq : beforeSeq !== null ? beforeSeq : 0
    return { messages: page, cursor, hasMore }
  }

  /** Strip internal hub bookkeeping from one intervention. */
  #publicIntervention(entry) {
    if (entry === null || typeof entry !== 'object') return null
    const eventId = typeof entry.eventId === 'string' ? entry.eventId : ''
    if (eventId === '') return null
    return {
      eventId,
      sessionId: typeof entry.sessionId === 'string' ? entry.sessionId : '',
      kind: typeof entry.kind === 'string' ? entry.kind : 'approval.request',
      createdAt: Number.isFinite(entry.createdAt) ? entry.createdAt : 0,
      data: entry.data ?? null,
    }
  }

  /** Build the panel snapshot consumed by the in-app configuration page. */
  async panelState() {
    const config = this.effectiveConfig()
    const publicUrls = this.#publicUrls()
    const lanUrls = this.#lanUrls()
    const fingerprint = this.#fingerprint()
    return buildState({
      name: config.name ?? 'dsh-gateway',
      version: GATEWAY_VERSION,
      fingerprint,
      fingerprintPretty: formatFingerprint(fingerprint),
      ports: { lan: this.lanPort, public: this.publicPort },
      mdns: {
        enabled: Boolean(config.mdns),
        active: Boolean(config.mdns) && this.lanPort > 0 && (this.mdns === null || this.mdns?.advertising !== false),
      },
      dsh: {
        connected: Boolean(this.dsh?.connected),
        clientId: typeof this.dsh?.eventsClientId === 'string' ? this.dsh.eventsClientId : null,
      },
      devices: this.auth?.devices?.() ?? [],
      pairing: this.auth?.currentPairing?.() ?? null,
      certificate: this.#certificate(),
      embedCertificate: config.qrEmbedCertificate === true,
      /** DNS names the served certificate carries (SAN), for the panel's list. */
      certificateNames: Array.isArray(this.tls?.domains) ? this.tls.domains : [],
      config,
      publicUrls,
      lanUrls,
      mtls: this.#mtlsState(),
      uptimeMs: Date.now() - this.startedAt,
      lastError: this.lastError,
    })
  }

  /**
   * The current pairing code (panel only), rendered for one edge.
   *
   * `mode` is a view selector, not stored state: the same one-shot code can be
   * shown as a LAN QR or a public HTTPS QR, and switching between them must not
   * invalidate the code the other view already displays.
   * @param {string} [mode] - `'lan'` | `'public'` (defaults to the code's own mode).
   */
  async panelPairing(mode = '') {
    const pairing = this.auth?.currentPairing?.() ?? null
    if (pairing === null) return null
    const selected = normalizePairingMode(mode, normalizePairingMode(pairing.mode, 'lan'))
    // Only an explicit request changes the remembered edge; a bare GET (the
    // poller re-reading the snapshot) keeps whatever the panel last showed.
    if (typeof mode === 'string' && mode !== '') this.auth?.setPairingMode?.(selected)
    return buildPairingView({
      pairing,
      fingerprint: this.#fingerprint(),
      name: this.effectiveConfig().name,
      mode: selected,
      certificate: this.#certificate(),
      embedCertificate: this.effectiveConfig().qrEmbedCertificate === true,
    })
  }

  /** Mint a fresh one-shot pairing code (panel only). */
  async panelPairingCreate(mode = '') {
    if (this.auth === null || typeof this.auth?.createPairingCode !== 'function') {
      throw new HttpError(503, 'dsh_unavailable', 'pairing is unavailable')
    }
    const selected = normalizePairingMode(mode, 'lan')
    const urls = this.#pairingUrls()
    const fingerprint = this.#fingerprint()
    const pairing = this.auth.createPairingCode(urls, { fingerprint, mode: selected })
    const view = await buildPairingView({
      pairing,
      fingerprint,
      name: this.effectiveConfig().name,
      mode: selected,
      certificate: this.#certificate(),
      embedCertificate: this.effectiveConfig().qrEmbedCertificate === true,
    })
    this.logger.info?.(`pairing code created (mode=${selected}, ttl=${Math.round((pairing.expiresAt - Date.now()) / 1000)}s, urls=${urls.length})`)
    return view
  }

  /** Revoke one paired device (panel only); its client certificates follow. */
  panelRevokeDevice(deviceId) {
    const revoked = this.auth?.revoke?.(deviceId) ?? false
    // auth.revoke 已经联动 pki.revokeByDevice；这里再兜一次，覆盖“只导出过证书、
    // 没有设备令牌”的 deviceId（幂等，已撤销的不会重复计数）。
    try {
      this.pki?.revokeByDevice?.(deviceId)
    } catch (error) {
      this.logger.warn?.('client certificate revocation failed: ' + (error?.message ?? error))
    }
    return revoked
  }

  /** 面板：证书 CA + 列表（契约 §5.2 GET /certificates）。 */
  async panelCertificates() {
    const pki = this.#requirePki()
    const fingerprint = pki.caFingerprint()
    return {
      ca: {
        certificate: pki.caCertificate(),
        fingerprint,
        fingerprintPretty: formatFingerprint(fingerprint),
      },
      certificates: pki.list().map((entry) => ({
        serial: entry.serial,
        deviceId: entry.deviceId ?? null,
        name: entry.name,
        createdAt: entry.createdAt,
        notAfter: entry.notAfter,
        revokedAt: entry.revokedAt ?? null,
        fingerprint: entry.fingerprint,
        issuedVia: entry.issuedVia,
      })),
    }
  }

  /**
   * 面板：生成一张可导出的客户端证书（契约 §5.2 POST /certificates）。
   * 网关生成密钥对并立即持久化，p12 用用户密码保护（PBE 3DES）。
   */
  async panelIssueCertificate({ name, deviceId, password } = {}) {
    const pki = this.#requirePki()
    const issued = await pki.issueForExport({ name, deviceId, password })
    return {
      certificate: {
        serial: issued.serial,
        name: issued.name,
        deviceId: issued.deviceId,
        notAfter: issued.notAfter,
        fingerprint: issued.fingerprint,
      },
      export: {
        filename: 'dsh-gateway-client-' + issued.serial + '.p12',
        mediaType: 'application/x-pkcs12',
        dataBase64: Buffer.from(issued.p12).toString('base64'),
        password: String(password),
      },
    }
  }

  /** 面板：按序列号撤销一张客户端证书（契约 §5.2 DELETE /certificates）。 */
  panelRevokeCertificate(serial) {
    return this.pki?.revoke?.(serial) ?? false
  }

  /**
   * Apply a config change made in the panel.
   *
   * `lanRequirePairing` and `mdns` stay runtime overrides (only the loader can
   * rewrite the profile). `certDomains` is different: the names are written to
   * the gateway's data directory and the certificate is re-issued on the spot,
   * so the operator gets a working certificate instead of a promise about the
   * next restart.
   * @param {Record<string, unknown>} body - `{key,value}` or a partial config object.
   * @returns {Promise<{applied:Record<string, unknown>, restartRequired:boolean, certificate?:object}>}
   */
  async panelConfigPatch(body) {
    const input = body !== null && typeof body === 'object' ? body : {}
    const patch = {}
    if (typeof input.key === 'string' && 'value' in input) {
      patch[input.key] = input.value
    } else {
      if ('lanRequirePairing' in input) patch.lanRequirePairing = input.lanRequirePairing
      if ('mdns' in input) patch.mdns = input.mdns
      if ('certDomains' in input) patch.certDomains = input.certDomains
    }
    const allowed = ['lanRequirePairing', 'mdns', 'certDomains']
    const unknown = Object.keys(patch).filter((key) => !allowed.includes(key))
    if (unknown.length > 0) throw new HttpError(400, 'invalid_request', `unsupported config key: ${unknown[0]}`)
    if (Object.keys(patch).length === 0) throw new HttpError(400, 'invalid_request', 'nothing to patch')
    const applied = {}
    let restartRequired = false
    if ('lanRequirePairing' in patch) {
      const value = Boolean(patch.lanRequirePairing)
      this.overrides.lanRequirePairing = value
      this.auth?.setLanRequirePairing?.(value)
      applied.lanRequirePairing = value
    }
    if ('mdns' in patch) {
      const value = Boolean(patch.mdns)
      this.overrides.mdns = value
      applied.mdns = value
      // The advertiser is owned by the plugin fiber; only a restart re-reads it.
      restartRequired = true
    }
    let certificate
    if ('certDomains' in patch) {
      const value = normalizeDomainList(patch.certDomains)
      this.overrides.certDomains = value
      applied.certDomains = value
      // Durable first: a certificate nobody can reproduce after a restart
      // would strand the phone on a fingerprint that is never issued again.
      if (this.domainsFile !== null) {
        try {
          writeDomainsFile(this.domainsFile, value)
        } catch (error) {
          this.logger.warn?.(`certDomains could not be persisted: ${error?.message ?? error}`)
        }
      }
      certificate = await this.#reissueCertificate(value)
    }
    this.logger.info?.(`panel config patched: ${Object.keys(applied).join(',')}`)
    return { applied, restartRequired, certificate }
  }

  /**
   * Re-issue the public certificate for `domains` and serve it immediately.
   *
   * A TLS server cannot swap its material in place, so a changed fingerprint
   * means the public listener is closed and rebuilt. Returns `null` when there
   * is no HTTPS edge, or when generation failed — the old listener is left
   * serving in that case rather than being torn down for nothing.
   * @param {string[]} domains
   * @returns {Promise<{fingerprint:string, domains:string[], restarted:boolean}|null>}
   */
  async #reissueCertificate(domains) {
    if (this.dir === '' || (Number(this.config.httpsPort) || 0) === 0) return null
    let material = null
    try {
      const primaryPublic = enumerateAddresses().public[0]
      material = await ensureTlsMaterial(this.dir, this.logger, {
        certDomains: domains,
        requiredIps: primaryPublic === undefined ? [] : [primaryPublic],
      })
    } catch (error) {
      this.logger.warn?.(`certificate re-issue failed: ${error?.message ?? error}`)
      return null
    }
    if (material === null) return null
    const changed = this.tls === null || material.fingerprint !== this.tls.fingerprint
    this.tls = material
    let restarted = false
    if (changed && this.started && !this.closed && this.publicServer !== null) {
      try {
        await this.#closePublic()
        await this.#openPublic()
        restarted = true
      } catch (error) {
        this.logger.error?.(`public listener could not adopt the new certificate: ${error?.message ?? error}`)
      }
    }
    return {
      fingerprint: material.fingerprint,
      domains: Array.isArray(material.domains) ? material.domains : [],
      restarted,
    }
  }
}

/** Build the `dshgw://pair` URI for a pairing entry (used by tests/scripts). */
export function gatewayPairingUri(input) {
  return pairingUri(input)
}

export default ApiServer
