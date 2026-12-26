// SPDX-License-Identifier: Apache-2.0
// Node 22.15+ · No dependencies or network access. Never distribute the private key.
import { createHash, createPrivateKey, createPublicKey, generateKeyPairSync, sign, verify } from 'node:crypto'
import { readFileSync, writeFileSync, realpathSync, mkdirSync, statSync, renameSync } from 'node:fs'
import { resolve, relative, isAbsolute, basename } from 'node:path'
import { crc32, deflateRawSync } from 'node:zlib'
import { pathToFileURL } from 'node:url'

const sha = data => createHash('sha256').update(data).digest()
function check(ok, reason) { if (!ok) throw new Error(reason) }
const envelope = (type, ...data) => Buffer.concat([Buffer.from(type + '\n'), ...data])
const inside = (root, item) => {
  const name = relative(root, item)
  return !isAbsolute(name) && name !== '..' && !/^\.\.[\\/]/.test(name)
}

// Small, single-disk ZIP. Only explicitly declared ASCII paths are included.
function zip(items) {
  const body = [], directory = []
  let offset = 0, centralSize = 0
  for (const [path, bytes] of items) {
    const name = Buffer.from(path), data = deflateRawSync(bytes)
    const local = Buffer.alloc(30)
    local.writeUInt32LE(0x04034b50)
    local.writeUInt16LE(20, 4)
    local.writeUInt16LE(8, 8)
    local.writeUInt16LE(33, 12)
    local.writeUInt32LE(crc32(bytes), 14)
    local.writeUInt32LE(data.length, 18)
    local.writeUInt32LE(bytes.length, 22)
    local.writeUInt16LE(name.length, 26)
    const central = Buffer.alloc(46)
    central.writeUInt32LE(0x02014b50)
    central.writeUInt16LE(20, 4)
    local.copy(central, 6, 4, 30)
    central.writeUInt32LE(offset, 42)
    body.push(local, name, data)
    directory.push(central, name)
    offset += local.length + name.length + data.length
    centralSize += central.length + name.length
  }
  const end = Buffer.alloc(22)
  end.writeUInt32LE(0x06054b50)
  end.writeUInt16LE(items.length, 8)
  end.writeUInt16LE(items.length, 10)
  end.writeUInt32LE(centralSize, 12)
  end.writeUInt32LE(offset, 16)
  return Buffer.concat([...body, ...directory, end])
}

export function build(manifest, load, key, feed) {
  check(/^https:\/\/[a-z0-9.-]+\.[a-z]{2,63}\/[A-Za-z0-9_./-]+\.json$/.test(feed)
    && feed.length <= 500 && new URL(feed).href === feed && !feed.slice(8).includes('//'), '请提供 HTTPS 清单直链')
  check(key.asymmetricKeyType === 'rsa' && key.asymmetricKeyDetails.modulusLength >= 2048
    && key.asymmetricKeyDetails.modulusLength <= 4096, '请使用 RSA 2048 至 4096 位私钥')
  const { schema, id, name, version, dataVersion, entry, files, pages, capabilities = [], domains = [] } = manifest
  check(schema === 3 && /^user\.[a-z][a-z0-9_]{0,42}$/.test(id) && typeof name === 'string'
    && name.trim() && name.length <= 40 && !/[\p{Cc}\p{Cf}]/u.test(name), '请核对小应用名称、标识和清单版本')
  for (const v of [version, dataVersion]) check(Number.isInteger(v) && v > 0 && v <= 999999, '版本必须是 1 至 999999 的整数')
  check(Array.isArray(files) && files.length <= 256 && new Set(files).size === files.length
    && Array.isArray(pages) && pages.includes(entry) && pages.every(p => files.includes(p))
    && new Set(pages).size === pages.length, '请核对 files、pages 和 entry')
  check(Array.isArray(capabilities) && (capabilities.length === 0 || capabilities.length === 1 && capabilities[0] === 'storage')
    && Array.isArray(domains) && domains.length === 0, '当前仅支持离线运行与可选 storage 能力')
  check(!('authorSignature' in manifest || 'jianUpdates' in manifest), '请从未签名的源码清单构建')
  let total = 0
  const entries = files.map(path => {
    check(typeof path === 'string' && path.length <= 180 && /^[a-zA-Z0-9_./-]+$/.test(path)
      && !path.split('/').some(s => !s || s === '.' || s === '..')
      && !['__jian.js', 'manifest.json'].includes(path)
      && /\.(html?|css|js|mjs|json|txt|csv|png|webp|jpe?g|gif|svg|ico|woff2?|ttf|mp3|wav|ogg|m4a|mp4|webm|vtt)$/i.test(path)
      && pages.includes(path) === /\.html?$/i.test(path), '资源路径或类型无效')
    const data = load(path)
    total += data.length
    check(total <= 32 << 20 && (!pages.includes(path) || data.length > 0 && data.length <= 2 << 20), '资源过大或页面为空')
    return [path, data]
  })
  const publicKey = createPublicKey(key).export({type: 'spki', format: 'der'})
  const base = JSON.stringify({...manifest, jianUpdates: {feed, publicKey: publicKey.toString('base64')}})
  const content = envelope('jian-package-v1', Buffer.from(base + '\n'), ...entries.map(([, data]) => sha(data)))
  const proof = sign('sha256', content, key)
  const header = Buffer.from(base.slice(0, -1) + ',"authorSignature":"' + proof.toString('base64') + '"}')
  check(header.length <= 65536 && total + header.length <= 32 << 20, '清单或资源过大')
  const bytes = zip([['manifest.json', header], ...entries])
  check(bytes.length <= 16 << 20, '安装包超过 16 MiB')
  const payload = Buffer.from(JSON.stringify({schema: 1, id, version, size: bytes.length, sha256: sha(bytes).toString('hex')}))
  const signed = envelope('jian-release-v1', payload)
  const signature = sign('sha256', signed, key)
  check(verify('sha256', content, key, proof) && verify('sha256', signed, key, signature), '签名复核失败')
  return {file: id + '-v' + version + '.jianapp', bytes, fingerprint: sha(publicKey).toString('hex').toUpperCase(),
    json: JSON.stringify({payload: payload.toString('base64'), signature: signature.toString('base64')}) + '\n'}
}

function run([action, src, secret, feed, out]) {
  if (action === 'keygen' && src && !secret) {
    const {privateKey} = generateKeyPairSync('rsa', {modulusLength: 3072})
    writeFileSync(src, privateKey.export({format: 'pem', type: 'pkcs8'}), {flag:'wx', mode:0o600})
    console.log('已生成作者私钥。请离线备份，切勿上传。')
    return
  }
  check(action === 'pack' && out, '用法：node publish.mjs keygen 私钥.pem 或 node publish.mjs pack 源码目录 私钥.pem 清单网址 输出目录')
  mkdirSync(out, {recursive:true})
  const root = realpathSync(src), key = realpathSync(secret), dest = realpathSync(out)
  check(!inside(root, key) && !inside(dest, key) && !inside(root, dest) && !inside(dest, root), '请分开存放作者私钥、源码和发布目录')
  const load = path => {
    const file = realpathSync(resolve(root, path))
    const stat = statSync(file)
    check(inside(root, file) && stat.isFile() && stat.size <= 32 << 20 && stat.nlink === 1, '资源应为源码目录内的独立文件')
    return readFileSync(file)
  }
  const manifest = JSON.parse(load('manifest.json').toString('utf8').replace(/^\uFEFF/, ''))
  const result = build(manifest, load, createPrivateKey(readFileSync(key)), feed)
  writeFileSync(resolve(dest, result.file), result.bytes, {flag:'wx'})
  const latest = resolve(dest, basename(feed))
  writeFileSync(latest + '.part', result.json, {flag:'wx'})
  renameSync(latest + '.part', latest)
  console.log('已生成', result.file, '和', basename(feed), '\n公钥 SHA-256', result.fingerprint)
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try { run(process.argv.slice(2)) }
  catch (failure) { console.error(failure.message); process.exitCode = 1 }
}
