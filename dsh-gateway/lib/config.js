/**
 * dsh-gateway configuration.
 *
 * The Cordis `Config` export is a schemastery schema so the DSH settings UI can
 * render the knobs; `resolveConfig` additionally normalizes a raw config object
 * for standalone use (tests, CLI smoke runs) where schemastery resolution is not
 * performed by the loader.
 *
 * @module dsh-gateway/lib/config
 */

import z from '@deepseek-ai/schemastery'
import { hostname } from 'node:os'
import { normalizeDomainList } from './util.js'

/** Defaults documented in docs/dsh-gateway-impl-plan.md §5. */
export const DEFAULTS = Object.freeze({
  httpPort: 7788,
  httpsPort: 7789,
  host: '0.0.0.0',
  mdns: true,
  lanRequirePairing: false,
  publicUrl: '',
  certDomains: [],
  qrEmbedCertificate: false,
  maxDevices: 4,
  approvalTtlMs: 1_800_000,
  ringSize: 2000,
  heartbeatMs: 20_000,
  idleTimeoutMs: 45_000,
  name: '',
  logFile: '',
  deviceTokenTtlDays: 0,
  clientCertDays: 3650,
  pairingCodeTtlMs: 600_000,
  translateEnabled: true,
  translateProvider: 'bing',
  translateTimeoutMs: 10_000,
  translateMaxTextChars: 4000,
  translateMaxResponseBytes: 1_048_576,
  translateCacheMaxEntries: 500,
})

/** Schemastery schema consumed by the DSH loader / settings UI. */
export const Config = z.object({
  httpPort: z.natural().default(DEFAULTS.httpPort).description('局域网 HTTP 端口，0 关闭'),
  httpsPort: z.natural().default(DEFAULTS.httpsPort).description('公网 HTTPS 端口，0 关闭'),
  host: z.string().default(DEFAULTS.host).description('监听地址（默认所有接口）'),
  mdns: z.boolean().default(DEFAULTS.mdns).description('是否广播 _dshgw._tcp'),
  lanRequirePairing: z.boolean().default(DEFAULTS.lanRequirePairing).description('局域网也要求设备令牌'),
  publicUrl: z.string().default(DEFAULTS.publicUrl).description('手动指定公网基址，如 https://[2408::1]:7789'),
  // Union on purpose: the panel sends free text (a user types `a.com, b.com`),
  // while YAML sends a list. Either shape lands, and `resolveConfig` normalizes
  // it into the array the certificate code expects.
  certDomains: z.union([z.array(z.string()), z.string()]).default(DEFAULTS.certDomains)
    .description('额外写进证书 SAN 的域名（DDNS 用），如 home.example.com；支持左侧通配 *.example.com；改动后需重启 DSH 重新生成证书'),
  qrEmbedCertificate: z.boolean().default(DEFAULTS.qrEmbedCertificate)
    .description('公网配对二维码是否内嵌完整证书（默认只带指纹：码更疏、更好扫）'),
  maxDevices: z.natural().default(DEFAULTS.maxDevices).description('同时在线设备上限'),
  approvalTtlMs: z.natural().default(DEFAULTS.approvalTtlMs).description('待审批在插件侧保留时长'),
  ringSize: z.natural().default(DEFAULTS.ringSize).description('事件 ring 保留条数'),
  heartbeatMs: z.natural().default(DEFAULTS.heartbeatMs).description('WS 服务端心跳间隔'),
  idleTimeoutMs: z.natural().default(DEFAULTS.idleTimeoutMs).description('WS 空闲判死阈值'),
  clientCertDays: z.natural().default(DEFAULTS.clientCertDays).min(1).max(3650)
    .description('公网 mTLS 客户端证书有效期（天），范围 1..3650'),
  name: z.string().default(DEFAULTS.name).description('网关显示名（默认主机名）'),
  logFile: z.string().default(DEFAULTS.logFile).description('日志文件路径，空表示 <dataDir>/gateway.log'),
  translateEnabled: z.boolean().default(DEFAULTS.translateEnabled).description('是否启用思考链翻译（/v1/translate）'),
  translateProvider: z.string().default(DEFAULTS.translateProvider).description('默认翻译提供方：bing 或 google'),
  translateTimeoutMs: z.natural().default(DEFAULTS.translateTimeoutMs).description('单次翻译超时（毫秒）'),
  translateMaxTextChars: z.natural().default(DEFAULTS.translateMaxTextChars).description('单次翻译文本上限（UTF-16 码元）'),
  translateMaxResponseBytes: z.natural().default(DEFAULTS.translateMaxResponseBytes).description('翻译响应正文上限（字节）'),
  translateCacheMaxEntries: z.natural().default(DEFAULTS.translateCacheMaxEntries).description('翻译缓存条目上限'),
})

/** Clamp one numeric config value into a sane range. */
function intOf(value, fallback, min, max) {
  const parsed = typeof value === 'number' ? value : Number.parseInt(String(value ?? ''), 10)
  if (!Number.isFinite(parsed)) return fallback
  return Math.min(max, Math.max(min, Math.trunc(parsed)))
}

/**
 * Resolve a raw plugin config object into a fully populated, validated config.
 * @param {Record<string, unknown>|undefined|null} raw - config as handed by the loader or tests.
 * @returns {typeof DEFAULTS & {name: string, logFile: string}} normalized config.
 */
export function resolveConfig(raw) {
  const input = raw !== null && typeof raw === 'object' ? raw : {}
  const config = { ...DEFAULTS }
  config.httpPort = intOf(input.httpPort, DEFAULTS.httpPort, 0, 65_535)
  config.httpsPort = intOf(input.httpsPort, DEFAULTS.httpsPort, 0, 65_535)
  config.host = typeof input.host === 'string' && input.host.trim() !== '' ? input.host.trim() : DEFAULTS.host
  config.mdns = input.mdns === undefined ? DEFAULTS.mdns : Boolean(input.mdns)
  config.lanRequirePairing = input.lanRequirePairing === undefined
    ? DEFAULTS.lanRequirePairing
    : Boolean(input.lanRequirePairing)
  config.publicUrl = typeof input.publicUrl === 'string' ? input.publicUrl.trim() : ''
  config.certDomains = normalizeDomainList(input.certDomains)
  config.qrEmbedCertificate = input.qrEmbedCertificate === undefined
    ? DEFAULTS.qrEmbedCertificate
    : Boolean(input.qrEmbedCertificate)
  config.maxDevices = intOf(input.maxDevices, DEFAULTS.maxDevices, 1, 64)
  config.approvalTtlMs = intOf(input.approvalTtlMs, DEFAULTS.approvalTtlMs, 1_000, 86_400_000)
  config.ringSize = intOf(input.ringSize, DEFAULTS.ringSize, 16, 100_000)
  config.heartbeatMs = intOf(input.heartbeatMs, DEFAULTS.heartbeatMs, 1_000, 120_000)
  config.idleTimeoutMs = intOf(input.idleTimeoutMs, DEFAULTS.idleTimeoutMs, 5_000, 600_000)
  config.name = typeof input.name === 'string' && input.name.trim() !== '' ? input.name.trim() : hostname()
  config.logFile = typeof input.logFile === 'string' ? input.logFile.trim() : ''
  config.translateEnabled = input.translateEnabled === undefined
    ? DEFAULTS.translateEnabled
    : Boolean(input.translateEnabled)
  config.translateProvider = typeof input.translateProvider === 'string' &&
    ['bing', 'google'].includes(input.translateProvider.trim().toLowerCase())
    ? input.translateProvider.trim().toLowerCase()
    : DEFAULTS.translateProvider
  config.translateTimeoutMs = intOf(input.translateTimeoutMs, DEFAULTS.translateTimeoutMs, 100, 120_000)
  config.translateMaxTextChars = intOf(input.translateMaxTextChars, DEFAULTS.translateMaxTextChars, 1, 100_000)
  config.translateMaxResponseBytes = intOf(input.translateMaxResponseBytes, DEFAULTS.translateMaxResponseBytes, 1024, 16_777_216)
  config.translateCacheMaxEntries = intOf(input.translateCacheMaxEntries, DEFAULTS.translateCacheMaxEntries, 0, 10_000)
  config.deviceTokenTtlDays = intOf(input.deviceTokenTtlDays, DEFAULTS.deviceTokenTtlDays, 0, 3650)
  config.clientCertDays = intOf(input.clientCertDays, DEFAULTS.clientCertDays, 1, 3650)
  config.pairingCodeTtlMs = intOf(input.pairingCodeTtlMs, DEFAULTS.pairingCodeTtlMs, 30_000, 3_600_000)
  if (config.httpPort !== 0 && config.httpPort === config.httpsPort) config.httpsPort = 0
  return config
}

export default Config
