/**
 * `lib/tls.js`: self-signed certificate material for the public HTTPS edge.
 *
 * Asserts the properties the APK depends on: the certificate is persisted and
 * reused across restarts (stable fingerprint), the fingerprint is the SHA-256
 * of the DER bytes, broken material is regenerated, and the produced key/cert
 * can actually terminate a TLS connection.
 *
 * @module dsh-gateway/test/tls.test
 */

import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readFileSync, writeFileSync } from 'node:fs'
import { createServer as createHttpsServer } from 'node:https'
import { join } from 'node:path'
import { after, before, describe, it } from 'node:test'

import { createResources, freePort, libStatus, makeTempDir } from './helper.mjs'

const status = await libStatus()
const missing = status.missing.includes('tls.js') ? ['tls.js'] : []
const reason = missing.length === 0 ? undefined : `lib modules not implemented yet: ${missing.join(', ')}`

describe('tls.js', { skip: reason }, async () => {
  const tlsModule = await import('../lib/tls.js')
  const {
    ensureTlsMaterial,
    fingerprintOfPem,
    formatFingerprint,
    localSubjectAltNames,
    certificateDnsNames,
    certificateIpAddresses,
    coversAddresses,
    coversDomains,
    pemToDer,
  } = tlsModule

  /** @type {ReturnType<typeof createResources>} */
  let resources
  /** @type {string} */
  let dir
  const logger = { info() {}, warn() {}, error() {}, debug() {} }

  before(async () => {
    resources = createResources()
    dir = await makeTempDir(resources)
  })

  after(async () => {
    await resources.disposeAll()
  })

  const subDir = () => join(dir, `tls-${Math.random().toString(16).slice(2)}`)
  const fakeInterfaces = (ipv4, ipv6) => ({
    WLAN: [
      { address: ipv4, family: 'IPv4', internal: false, mac: '14:13:33:1e:4e:61', netmask: '', cidr: '' },
      { address: ipv6, family: 'IPv6', internal: false, mac: '14:13:33:1e:4e:61', netmask: '', cidr: '' },
    ],
  })

  it('generates and persists a self-signed certificate', async () => {
    const target = subDir()
    const material = await ensureTlsMaterial(target, logger)
    assert.ok(material, 'material should be generated')
    assert.equal(material.created, true)
    assert.match(material.fingerprint, /^[0-9a-f]{64}$/)
    assert.equal(material.certPath, join(target, 'tls', 'cert.pem'))
    assert.equal(material.keyPath, join(target, 'tls', 'key.pem'))
    assert.match(material.cert, /-----BEGIN CERTIFICATE-----/)
    assert.match(material.key, /-----BEGIN (RSA )?PRIVATE KEY-----/)
    assert.equal(readFileSync(material.certPath, 'utf8'), material.cert)
    assert.equal(readFileSync(material.keyPath, 'utf8'), material.key)
  })

  it('reuses the stored material with a stable fingerprint', async () => {
    const target = subDir()
    const first = await ensureTlsMaterial(target, logger)
    const second = await ensureTlsMaterial(target, logger)
    assert.equal(first.created, true)
    assert.equal(second.created, false)
    assert.equal(second.fingerprint, first.fingerprint)
    assert.equal(second.cert, first.cert)
    assert.equal(second.key, first.key)
  })

  it('computes the fingerprint from the DER bytes', async () => {
    const target = subDir()
    const material = await ensureTlsMaterial(target, logger)
    const der = pemToDer(material.cert)
    assert.ok(Buffer.isBuffer(der))
    const expected = createHash('sha256').update(der).digest('hex')
    assert.equal(fingerprintOfPem(material.cert), expected)
    assert.equal(material.fingerprint, expected)
    assert.equal(der[0], 0x30, 'DER should start with a SEQUENCE tag')
    assert.match(formatFingerprint(expected), /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/)
    assert.equal(formatFingerprint(''), '')
  })

  it('regenerates after corrupt stored material', async () => {
    const target = subDir()
    const first = await ensureTlsMaterial(target, logger)
    writeFileSync(first.certPath, 'not a certificate', 'utf8')
    const second = await ensureTlsMaterial(target, logger)
    assert.ok(second)
    assert.equal(second.created, true)
    assert.notEqual(second.fingerprint, first.fingerprint)
    assert.match(readFileSync(second.certPath, 'utf8'), /BEGIN CERTIFICATE/)
  })

  it('regenerates a mismatched key/cert pair', async () => {
    const target = subDir()
    const first = await ensureTlsMaterial(target, logger)
    const other = await ensureTlsMaterial(subDir(), logger)
    // Cert from `first`, key from `other`: cannot form a secure context.
    writeFileSync(first.keyPath, other.key, 'utf8')
    const repaired = await ensureTlsMaterial(target, logger)
    assert.equal(repaired.created, true)
    assert.match(repaired.cert, /BEGIN CERTIFICATE/)
  })

  it('stays usable when the data directory is under a missing parent', async () => {
    const target = join(subDir(), 'nested', 'deeper')
    const material = await ensureTlsMaterial(target, logger)
    assert.ok(material)
    assert.equal(material.created, true)
  })

  it('lists localhost and loopback SANs', () => {
    const san = localSubjectAltNames('test-machine')
    assert.ok(san.dns.includes('localhost'))
    assert.ok(san.dns.includes('test-machine'))
    assert.ok(san.ips.includes('127.0.0.1'))
    assert.ok(san.ips.includes('::1'))
  })

  it('terminates a real TLS connection', async () => {
    const material = await ensureTlsMaterial(subDir(), logger)
    const server = createHttpsServer({ key: material.key, cert: material.cert }, (req, res) => {
      res.writeHead(200, { 'content-type': 'application/json' })
      res.end(JSON.stringify({ ok: true, url: req.url }))
    })
    const port = await freePort()
    await new Promise((resolve, reject) => {
      server.once('error', reject)
      server.listen(port, '127.0.0.1', resolve)
    })
    try {
      const { secureRequest } = await import('./helper.mjs')
      const response = await secureRequest({ port, path: '/tls-check' })
      assert.equal(response.status, 200)
      assert.deepEqual(response.json, { ok: true, url: '/tls-check' })
    } finally {
      server.closeAllConnections?.()
      await new Promise((resolve) => server.close(() => resolve()))
    }
  })

  it('puts configured DDNS names into the SAN', async () => {
    const target = subDir()
    const material = await ensureTlsMaterial(target, logger, {
      certDomains: ['home.example.com', '*.ddns.example.net'],
    })
    assert.ok(material)
    assert.equal(material.created, true)
    const names = certificateDnsNames(material.cert)
    assert.ok(names.includes('home.example.com'), 'exact DDNS name must be in the SAN')
    assert.ok(names.includes('*.ddns.example.net'), 'wildcard must ride through verbatim')
    // The machine's own names stay: a phone on the LAN must keep working.
    assert.ok(names.includes('localhost'))
    assert.deepEqual(material.domains, names)
  })

  it('reuses material that already covers the configured names', async () => {
    const target = subDir()
    const first = await ensureTlsMaterial(target, logger, { certDomains: ['home.example.com'] })
    // A subset of a wildcard entry is already covered, so nothing is re-issued.
    const second = await ensureTlsMaterial(target, logger, { certDomains: ['home.example.com'] })
    assert.equal(second.created, false)
    assert.equal(second.fingerprint, first.fingerprint)
    const wild = await ensureTlsMaterial(target, logger, { certDomains: ['*.ddns.example.net'] })
    assert.equal(wild.created, true)
    const covered = await ensureTlsMaterial(target, logger, { certDomains: ['a.ddns.example.net'] })
    assert.equal(covered.created, false, 'a wildcard entry covers its subdomains')
  })

  it('re-issues when a new domain is added', async () => {
    const target = subDir()
    const first = await ensureTlsMaterial(target, logger, { certDomains: ['home.example.com'] })
    const second = await ensureTlsMaterial(target, logger, { certDomains: ['home.example.com', 'other.example.org'] })
    assert.equal(second.created, true)
    assert.notEqual(second.fingerprint, first.fingerprint)
    assert.ok(certificateDnsNames(second.cert).includes('other.example.org'))
  })

  it('does not re-issue when no domains are configured', async () => {
    const target = subDir()
    const first = await ensureTlsMaterial(target, logger)
    const second = await ensureTlsMaterial(target, logger, { certDomains: [] })
    assert.equal(second.created, false)
    assert.equal(second.fingerprint, first.fingerprint)
  })

  it('re-issues stale material when the advertised public address changes', async () => {
    const target = subDir()
    const oldIp = '240e:398:b4d4:9ef0::a51'
    const newIp = '240e:398:b4d4:9ef0:b5e7:2115:36b0:685f'
    const first = await ensureTlsMaterial(target, logger, {
      interfaces: fakeInterfaces('192.168.31.248', oldIp),
      requiredIps: [oldIp],
    })
    assert.equal(first.created, true)
    assert.ok(certificateIpAddresses(first.cert).includes(oldIp))
    const again = await ensureTlsMaterial(target, logger, {
      interfaces: fakeInterfaces('192.168.31.248', oldIp),
      requiredIps: [oldIp],
    })
    assert.equal(again.created, false, 'the same address keeps the pinned certificate')
    assert.equal(again.fingerprint, first.fingerprint)
    // A certificate cached on an earlier Wi-Fi / IPv6 lease lacks the new
    // address in its IP SAN, so hostname verification would fail every time.
    const moved = await ensureTlsMaterial(target, logger, {
      interfaces: fakeInterfaces('192.168.31.248', newIp),
      requiredIps: [newIp],
    })
    assert.equal(moved.created, true)
    assert.notEqual(moved.fingerprint, first.fingerprint)
    const ips = certificateIpAddresses(moved.cert)
    assert.ok(ips.includes(newIp))
    assert.equal(ips.includes(oldIp), false, 'the stale address does not linger in the new SAN')
  })

  it('compares certificate IP SAN entries in canonical IPv6 form', () => {
    assert.equal(coversAddresses(
      ['240E:398:B4D4:9EF0:0:0:0:0'],
      ['240e:398:b4d4:9ef0::'],
    ), true)
    assert.equal(coversAddresses(['192.168.31.248'], ['192.168.31.248']), true)
    assert.equal(coversAddresses(['192.168.31.248'], ['192.168.31.249']), false)
    assert.equal(coversAddresses([], []), true)
  })


  it('accepts both list and free-text config shapes', async () => {
    // The panel sends a string, YAML sends a list; both must survive the
    // schema and reach the certificate code as the same array.
    const { Config, resolveConfig } = await import('../lib/config.js')
    const fromList = resolveConfig(Config({ certDomains: ['home.example.com', '*.ddns.example.net'] }))
    assert.deepEqual(fromList.certDomains, ['home.example.com', '*.ddns.example.net'])
    const fromText = resolveConfig(Config({ certDomains: 'Home.Example.com, *.ddns.example.net' }))
    assert.deepEqual(fromText.certDomains, ['home.example.com', '*.ddns.example.net'])
    assert.deepEqual(resolveConfig(Config({})).certDomains, [])
    // Junk is dropped, not fatal: one bad entry must not lose the good ones.
    assert.deepEqual(resolveConfig(Config({ certDomains: '10.0.0.1, ok.example.org' })).certDomains, ['ok.example.org'])
  })

  it('matches wildcards the way a client does', () => {
    assert.equal(coversDomains(['*.example.com'], ['a.example.com']), true)
    assert.equal(coversDomains(['*.example.com'], ['example.com']), false)
    assert.equal(coversDomains(['*.example.com'], ['*.example.com']), true)
    assert.equal(coversDomains(['a.example.com'], ['*.example.com']), false)
    assert.equal(coversDomains([], []), true)
    assert.equal(coversDomains(['a.example.com'], ['b.example.com']), false)
  })

  it('normalizes the names a user types', async () => {
    const { normalizeDomainList } = await import('../lib/util.js')
    assert.deepEqual(normalizeDomainList(['Home.Example.com', 'home.example.com']), ['home.example.com'])
    assert.deepEqual(normalizeDomainList('a.example.com, b.example.net'), ['a.example.com', 'b.example.net'])
    assert.deepEqual(normalizeDomainList(['https://nas.example.org:7789/x']), ['nas.example.org'])
    // IP literals belong in the IP SAN list; junk and TLD wildcards are refused.
    assert.deepEqual(normalizeDomainList(['10.0.0.1', '*.com', 'bad_name!', '']), [])
    assert.deepEqual(normalizeDomainList(undefined), [])
  })
})
