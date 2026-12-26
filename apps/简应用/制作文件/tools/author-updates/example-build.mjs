// SPDX-License-Identifier: Apache-2.0
// Builds an isolated test pair. No demo private key is saved.
import { build } from './publish.mjs'
import { generateKeyPairSync } from 'node:crypto'
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { resolve } from 'node:path'
const [, , feed, out] = process.argv
if (!feed?.endsWith('/latest.json') || !out) throw Error('Provide https://…/latest.json and an empty output directory.')
const {privateKey} = generateKeyPairSync('rsa', {modulusLength: 2048})
const load = path => readFileSync(new URL('./example/' + path, import.meta.url))
const manifest = JSON.parse(load('manifest.json'))
mkdirSync(out, {recursive:true})
for (const version of [1, 2]) {
  const entry = build({...manifest, version}, path => {
    const contents = load(path)
    if (version === 2) return contents
    return Buffer.from(contents.toString().replace('示例 v2', '示例 v1').replace(/<div>非空段落.*?<\/div>/, '')
      .split('\n').filter(line => !line.includes("'#lines'")).join('\n'))
  }, privateKey, feed)
  writeFileSync(resolve(out, entry.file), entry.bytes, {flag: 'wx'})
  if (version === 2) writeFileSync(resolve(out, 'latest.json'), entry.json, {flag: 'wx'})
  console.log(entry.file, entry.bytes.length, entry.fingerprint)
}
