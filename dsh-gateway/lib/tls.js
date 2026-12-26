/**
 * Self-signed TLS material for the public HTTPS edge (`:7789`).
 *
 * The APK pins the certificate SHA-256 fingerprint that is embedded in the
 * pairing QR code, so the certificate must stay stable across restarts: the
 * generated key/cert pair is persisted under `$DSH_HOME/dsh-gateway/tls/` and
 * only regenerated when the stored material is missing, broken, no longer
 * covers the names the operator configured, or no longer covers the public IP
 * address currently advertised to clients.
 *
 * A rotating address is the normal case for a public entry point: an IPv6
 * delegated by the ISP changes on every lease, so the phone dials a DDNS name
 * instead. `certDomains` puts those names into the SAN, which is what makes
 * host-name verification (and therefore the API-level TLS check) succeed for
 * a name whose A/AAAA record points at an address the interface list has
 * never seen.
 *
 * Responsibilities:
 *   - create the data directory lazily,
 *   - gather subjectAltName entries for localhost, the host name, every
 *     configured `certDomains` name and every non-internal interface address
 *     (IPv4 + IPv6),
 *   - regenerate when the stored certificate no longer covers those names or
 *     the current public address,
 *   - generate a self-signed certificate with `selfsigned`,
 *   - return `{ key, cert, fingerprint, created, certPath, keyPath }` where the
 *     fingerprint is the SHA-256 hex of the DER bytes (what the APK pins).
 *
 * Failure policy: TLS is optional infrastructure for this plugin. A broken
 * material directory is repaired by regenerating; an unrecoverable generation
 * failure is logged and reported as `null` so the LAN HTTP edge still boots.
 *
 * @module dsh-gateway/lib/tls
 */

import { createHash, X509Certificate } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { isIP } from 'node:net'
import { networkInterfaces, hostname } from 'node:os'
import { join } from 'node:path'
import { createSecureContext } from 'node:tls'
import selfsigned from 'selfsigned'
import { ensureDir, fileExists, normalizeDomainList, readJsonFile, writeFileAtomic } from './util.js'

/** Certificate lifetime: long-lived on purpose (rotation invalidates every paired device). */
const CERT_DAYS = 3650

/** RSA key size, fast enough to generate on first boot. */
const KEY_SIZE = 2048

/** DER bytes of a PEM certificate. */
export function pemToDer(pem) {
  if (typeof pem !== 'string') return null
  const match = /-----BEGIN CERTIFICATE-----([\s\S]+?)-----END CERTIFICATE-----/.exec(pem)
  if (match === null) return null
  try {
    return Buffer.from(match[1].replace(/[\s\r\n]+/g, ''), 'base64')
  } catch {
    return null
  }
}

/** SHA-256 hex fingerprint of a PEM certificate (matches what the APK pins). */
export function fingerprintOfPem(pem) {
  const der = pemToDer(pem)
  if (der === null || der.length === 0) return null
  return createHash('sha256').update(der).digest('hex')
}

/** Human readable fingerprint grouped as `AA:BB:…` for the admin page. */
export function formatFingerprint(fingerprint) {
  if (typeof fingerprint !== 'string' || fingerprint === '') return ''
  const pairs = fingerprint.toUpperCase().match(/.{2}/g) ?? []
  return pairs.join(':')
}

/**
 * Base64url of the DER bytes — the compact form that rides inside the QR code.
 *
 * PEM armour and its line breaks cost roughly 150 extra URL-encoded characters,
 * and the certificate is by far the longest field of a public pairing link. DER
 * is the smallest reversible encoding, and the APK only needs the bytes back to
 * pin the exact certificate the phone is about to trust.
 * @param {string} pem
 * @returns {string|null} base64url DER, or null when the PEM is unusable.
 */
export function certificateBase64Url(pem) {
  const der = pemToDer(pem)
  if (der === null || der.length === 0) return null
  return Buffer.from(der).toString('base64url')
}

/**
 * Collect subjectAltName descriptors for this machine.
 *
 * Configured names are added first: they are the ones the operator depends on
 * when the address itself is not stable.
 * @param {string} [commonName]
 * @param {string[]} [extraDomains] - names from `certDomains`, already normalized.
 * @param {Record<string, Array<object>|undefined>} [interfaces] - `os.networkInterfaces()` seam for tests.
 * @returns {{ dns: string[], ips: string[] }}
 */
export function localSubjectAltNames(commonName = hostname(), extraDomains = [], interfaces) {
  const dns = new Set()
  const ips = new Set(['127.0.0.1', '::1'])
  const base = String(commonName || '').trim()
  for (const domain of Array.isArray(extraDomains) ? extraDomains : []) {
    const value = String(domain ?? '').trim().toLowerCase()
    if (value !== '') dns.add(value)
  }
  if (base !== '') {
    dns.add(base)
    dns.add('localhost')
    if (!base.includes('.')) dns.add(`${base}.local`)
  } else {
    dns.add('localhost')
  }
  let table = interfaces
  if (table === undefined || table === null) {
    try {
      table = networkInterfaces()
    } catch {
      table = {}
    }
  }
  if (typeof table !== 'object') table = {}
  for (const addresses of Object.values(table)) {
    for (const address of addresses ?? []) {
      if (address === null || typeof address !== 'object' || address.internal) continue
      const value = String(address.address ?? '').split('%')[0]
      if (value === '' || value === '0.0.0.0' || value === '::') continue
      if (address.family === 'IPv4' || address.family === 4 || value.includes('.')) {
        ips.add(value)
      } else if (value.includes(':')) {
        ips.add(value)
      }
    }
  }
  ips.add('127.0.0.1')
  ips.add('::1')
  return { dns: [...dns], ips: [...ips] }
}

/** Build the `selfsigned` extension set, including SAN. */
function buildExtensions(commonName, extraDomains, interfaces) {
  const { dns, ips } = localSubjectAltNames(commonName, extraDomains, interfaces)
  const altNames = []
  for (const value of dns) altNames.push({ type: 2, value })
  for (const value of ips) altNames.push({ type: 7, ip: value })
  return [
    { name: 'basicConstraints', cA: false },
    { name: 'keyUsage', digitalSignature: true, keyEncipherment: true },
    { name: 'extKeyUsage', serverAuth: true },
    { name: 'subjectAltName', altNames },
  ]
}

/** Validate that a stored key/cert pair is usable and matches itself. */
function loadUsableMaterial(cert, key) {
  if (typeof cert !== 'string' || typeof key !== 'string') return false
  if (cert.trim() === '' || key.trim() === '') return false
  try {
    // Throws when the certificate is malformed.
    const parsed = new X509Certificate(cert)
    if (parsed.ca === true) return false
    // Throws when key and certificate do not belong together.
    createSecureContext({ cert, key })
    return true
  } catch {
    return false
  }
}

/** Read a UTF-8 file without throwing. */
function readIfExists(file) {
  try {
    if (!fileExists(file)) return null
    return readFileSync(file, 'utf8')
  } catch {
    return null
  }
}

/**
 * Ensure persistent TLS material exists.
 *
 * @param {string} dir - gateway data directory (`$DSH_HOME/dsh-gateway`).
 * @param {{info?:Function,warn?:Function,error?:Function,debug?:Function}} [logger]
 * @param {{commonName?:string, certDomains?:string[], force?:boolean, interfaces?:object, requiredIps?:string[]}} [options]
 * @returns {Promise<{key:string,cert:string,fingerprint:string,created:boolean,certPath:string,keyPath:string,domains:string[]}|null>}
 *   material package, or `null` when generation failed (HTTPS edge degrades).
 */
export async function ensureTlsMaterial(dir, logger, options = {}) {
  const commonName = typeof options.commonName === 'string' && options.commonName.trim() !== ''
    ? options.commonName.trim()
    : hostname()
  const domains = localDomainsOf(options.certDomains)
  const requiredIps = Array.isArray(options.requiredIps) ? options.requiredIps : []
  const tlsDir = join(dir, 'tls')
  const certPath = join(tlsDir, 'cert.pem')
  const keyPath = join(tlsDir, 'key.pem')

  ensureDir(tlsDir)
  if (!options.force) {
    const cert = readIfExists(certPath)
    const key = readIfExists(keyPath)
    if (cert !== null && key !== null && loadUsableMaterial(cert, key)) {
      const fingerprint = fingerprintOfPem(cert)
      const stored = [...certificateDnsNames(cert)]
      const storedIps = certificateIpAddresses(cert)
      if (fingerprint !== null && coversDomains(stored, domains) && coversAddresses(storedIps, requiredIps)) {
        return { key, cert, fingerprint, created: false, certPath, keyPath, domains: stored }
      }
      // A stored certificate that misses the configured DDNS host or today's
      // public IP would fail hostname verification. The old one was issued on
      // another network; pinning it again is worse than a new certificate, so
      // regenerate instead of silently serving the stale SAN.
      logger?.warn?.('stored TLS certificate does not cover the configured certDomains or current public address; regenerating')
    } else if (cert !== null || key !== null) {
      logger?.warn?.('TLS material is incomplete or invalid; regenerating certificate')
    }
  }

  let pems
  try {
    pems = selfsigned.generate(
      [{ name: 'commonName', value: commonName }],
      {
        days: CERT_DAYS,
        keySize: KEY_SIZE,
        algorithm: 'sha256',
        extensions: buildExtensions(commonName, domains, options.interfaces),
      },
    )
  } catch (error) {
    logger?.error?.(`TLS certificate generation failed: ${error?.message ?? error}`)
    return null
  }

  const key = pems?.private
  const cert = pems?.cert
  if (typeof key !== 'string' || typeof cert !== 'string' || !loadUsableMaterial(cert, key)) {
    logger?.error?.('TLS certificate generation produced unusable material')
    return null
  }
  const fingerprint = fingerprintOfPem(cert)
  if (fingerprint === null) {
    logger?.error?.('TLS certificate fingerprint could not be computed')
    return null
  }

  try {
    writeFileAtomic(keyPath, key, 0o600)
    writeFileAtomic(certPath, cert, 0o644)
  } catch (error) {
    logger?.error?.(`TLS material could not be persisted: ${error?.message ?? error}`)
    return null
  }

  // Report what the certificate actually carries, not just what was asked for
  // (the SAN also holds localhost, the host name and every interface address).
  const issued = certificateDnsNames(cert)
  logger?.info?.(`generated self-signed TLS certificate fp=${formatFingerprint(fingerprint)}`
    + (domains.length > 0 ? ` san=${domains.join(',')}` : ''))
  return { key, cert, fingerprint, created: true, certPath, keyPath, domains: issued }
}

/**
 * The configured extra names, normalized and de-duplicated.
 *
 * `resolveConfig` already normalizes them; this repeats the work because
 * `ensureTlsMaterial` is also called from scripts and tests with raw options.
 * @param {unknown} value
 * @returns {string[]}
 */
export function localDomainsOf(value) {
  const out = []
  for (const item of Array.isArray(value) ? value : []) {
    const name = String(item ?? '').trim().toLowerCase()
    if (name !== '' && !out.includes(name)) out.push(name)
  }
  return out
}

/**
 * Read the operator's extra names from one small JSON file, or `[]`.
 *
 * This is the durable half of `certDomains`: the panel cannot write the
 * profile's `cordis.patch.yml` (that file belongs to the DSH loader), so it
 * records the names in the gateway's own data directory instead. The file is
 * read on every boot and merged into the effective config, which is what makes
 * a saved name survive a restart at all.
 * @param {string} file
 * @returns {string[]}
 */
export function readDomainsFile(file) {
  const raw = readJsonFile(file)
  if (raw === null || typeof raw !== 'object') return []
  return normalizeDomainList(raw.certDomains)
}

/**
 * Persist the operator's extra names next to the certificate.
 *
 * Written atomically (temp + rename) so a crash mid-write cannot leave a
 * half-parsed file behind that would silently drop the operator's names.
 * @param {string} file
 * @param {string[]} domains
 */
export function writeDomainsFile(file, domains) {
  const value = normalizeDomainList(domains)
  writeFileAtomic(file, JSON.stringify({ certDomains: value }, null, 2), 0o644)
}

/**
 * DNS names carried by one PEM certificate.
 *
 * `subjectAltName` is the only place modern clients look, so it — not the
 * subject CN — decides whether a DDNS name verifies.
 * @param {string} pem
 * @returns {string[]}
 */
export function certificateDnsNames(pem) {
  let names = []
  try {
    const parsed = new X509Certificate(pem)
    const san = typeof parsed.subjectAltName === 'string' ? parsed.subjectAltName : ''
    names = san
      .split(',')
      .map((entry) => entry.trim())
      .filter((entry) => entry.startsWith('DNS:'))
      .map((entry) => entry.slice(4).trim().toLowerCase())
  } catch {
    return []
  }
  return [...new Set(names.filter((name) => name !== ''))]
}

/** Canonical lowercase form of an IPv4/IPv6 literal, or `''` when it is not an IP. */
function canonicalIp(value) {
  const raw = String(value ?? '').trim().replace(/^\[|\]$/g, '')
  const family = isIP(raw)
  if (family === 4) return raw
  if (family !== 6) return ''
  try {
    return new URL(`http://[${raw}]/`).hostname.slice(1, -1)
  } catch {
    return raw.toLowerCase()
  }
}

/**
 * IP addresses carried by one PEM certificate's subjectAltName.
 * Node prints SAN IPv6 as expanded uppercase, so entries are canonicalized
 * before callers compare them with `os.networkInterfaces()` values.
 * @param {string} pem
 * @returns {string[]}
 */
export function certificateIpAddresses(pem) {
  let addresses = []
  try {
    const parsed = new X509Certificate(pem)
    const san = typeof parsed.subjectAltName === 'string' ? parsed.subjectAltName : ''
    addresses = san
      .split(',')
      .map((entry) => entry.trim())
      .filter((entry) => /^IP Address:/i.test(entry))
      .map((entry) => canonicalIp(entry.slice('IP Address:'.length)))
      .filter((address) => address !== '')
  } catch {
    return []
  }
  return [...new Set(addresses)]
}

/**
 * Whether the certificate already covers every address a client may dial.
 * IPv6 forms are compared canonically (`0:0:…:1` and `::1` are the same host).
 * @param {string[]} present - addresses from {@link certificateIpAddresses}.
 * @param {string[]} wanted - currently advertised public addresses.
 * @returns {boolean}
 */
export function coversAddresses(present, wanted) {
  if (!Array.isArray(wanted) || wanted.length === 0) return true
  const have = new Set((Array.isArray(present) ? present : []).map(canonicalIp).filter((address) => address !== ''))
  return wanted.every((address) => {
    const normalized = canonicalIp(address)
    return normalized === '' || have.has(normalized)
  })
}

/**
 * Whether one certificate already names every configured domain.
 *
 * A wildcard entry covers its own subdomains, which is exactly how a client
 * evaluates it, so `*.example.com` satisfies `home.example.com`. A configured
 * wildcard is satisfied only by the identical wildcard entry: broadening it to
 * every subdomain of a real certificate would silently accept a mismatch.
 * @param {string[]} present - names from {@link certificateDnsNames}.
 * @param {string[]} wanted - names from {@link localDomainsOf}.
 * @returns {boolean}
 */
export function coversDomains(present, wanted) {
  if (!Array.isArray(wanted) || wanted.length === 0) return true
  const names = Array.isArray(present) ? present : []
  return wanted.every((domain) => names.includes(domain)
    || names.includes('*.' + domain.split('.').slice(1).join('.')))
}
export default {
  ensureTlsMaterial,
  fingerprintOfPem,
  formatFingerprint,
  certificateBase64Url,
  localSubjectAltNames,
  certificateDnsNames,
  certificateIpAddresses,
  coversAddresses,
  readDomainsFile,
  writeDomainsFile,
  coversDomains,
  localDomainsOf,
  pemToDer,
}
