import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const root = path.resolve(__dirname, '..', '..')
const source = path.resolve(root, 'vue/RuoYi-Vue3/src/assets/styles/knows/tokens.css')
const out = path.resolve(root, 'miniapp/src/styles/tokens.css')

if (!fs.existsSync(source)) {
  console.error(`[sync-knows-tokens] source not found: ${source}`)
  process.exit(1)
}

const raw = fs.readFileSync(source, 'utf8')

// Convert px numeric values to rpx (1px = 2rpx). Matches integers/decimals followed by px.
const converted = raw.replace(/(-?\d+(?:\.\d+)?)px\b/g, (_m, num) => {
  const n = Number(num)
  if (!Number.isFinite(n)) return _m
  const rpx = n * 2
  // keep integers clean (e.g. 8rpx not 8.0rpx)
  const outNum = Number.isInteger(rpx) ? String(rpx) : String(rpx)
  return `${outNum}rpx`
})

// Inject canvas alias per M4 plan (§2.3): #F5F6F7 as canvas alias, brand primary stays #145E63.
const withCanvas = converted.replace(
  /(--knows-surface-page:\s*var\(--knows-neutral-75\);)/,
  `$1\n  --knows-bg-canvas: #F5F6F7;`
)

const banner = `/* AUTO-SYNCED by miniapp/scripts/sync-knows-tokens.mjs. DO NOT HAND-EDIT.
 * Source of truth: vue/RuoYi-Vue3/src/assets/styles/knows/tokens.css
 * Rule: 1px = 2rpx (numeric px tokens only). Colors/rgba/duration/easing preserved.
 * Brand primary locked to #145E63. Canvas alias --knows-bg-canvas added for M4.
 * Pure static tokens; no dark theme output.
 */
`

// Replace the original header block (up to and including the first :root { line's preceding comment) with our banner
const body = withCanvas.replace(/\/\*[\s\S]*?\*\/\s*(?=:root\s*\{)/, banner)

fs.mkdirSync(path.dirname(out), { recursive: true })
fs.writeFileSync(out, body, 'utf8')

const pxLeft = (body.match(/-?\d+(?:\.\d+)?px\b/g) || []).filter((v) => !v.includes('0px'))
console.log(`[sync-knows-tokens] wrote ${path.relative(root, out)}`)
console.log(`[sync-knows-tokens] remaining non-zero px tokens: ${pxLeft.length}`)
if (pxLeft.length > 0) {
  console.log(`[sync-knows-tokens] remaining: ${pxLeft.join(', ')}`)
}
