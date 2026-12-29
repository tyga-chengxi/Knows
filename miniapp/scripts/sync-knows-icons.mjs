import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const root = path.resolve(__dirname, '..', '..')
const iconsDir = path.resolve(root, 'vue/RuoYi-Vue3/src/components/KnowsIcon/icons')
const outTs = path.resolve(root, 'miniapp/src/components/KnowsIcon/icons.ts')

if (!fs.existsSync(iconsDir)) {
  console.error(`[sync-knows-icons] source dir not found: ${iconsDir}`)
  process.exit(1)
}

const files = fs.readdirSync(iconsDir).filter((f) => f.toLowerCase().endsWith('.svg')).sort()
const errors = []
const icons = {}

for (const file of files) {
  const name = file.replace(/\.svg$/i, '')
  const raw = fs.readFileSync(path.join(iconsDir, file), 'utf8').trim()

  // validations per plan
  if (!/viewBox="0 0 24 24"/.test(raw)) errors.push(`${name}: missing viewBox="0 0 24 24"`)
  if (!/stroke="currentColor"/.test(raw)) errors.push(`${name}: missing stroke="currentColor"`)
  if (/<style[\s>]/i.test(raw)) errors.push(`${name}: forbidden <style>`)
  if (/<foreignObject[\s>]/i.test(raw)) errors.push(`${name}: forbidden <foreignObject>`)
  if (/<script[\s>]/i.test(raw)) errors.push(`${name}: forbidden <script>`)
  if (/\b(?:xlink:)?href\s*=\s*["'](?!#)/i.test(raw)) errors.push(`${name}: forbidden external href`)
  if (/\bid\s*=\s*["']/i.test(raw)) errors.push(`${name}: forbidden id attribute`)
  if (/\burl\(/i.test(raw)) errors.push(`${name}: forbidden url() reference`)

  const body = raw
    .replace(/^<svg[^>]*>/i, '')
    .replace(/<\/svg>\s*$/i, '')
    .trim()
  if (!body) errors.push(`${name}: empty icon body`)
  icons[name] = body
}

if (errors.length > 0) {
  console.error('[sync-knows-icons] validation failed:')
  for (const e of errors) console.error(` - ${e}`)
  process.exit(1)
}

const entries = Object.keys(icons).sort().map((name) => {
  // store as single-quoted string with escaped single quotes/backslashes
  const body = icons[name].replace(/\\/g, '\\\\').replace(/'/g, "\\'")
  return `  '${name}': '${body}'`
})

const content = `// AUTO-SYNCED by miniapp/scripts/sync-knows-icons.mjs. DO NOT HAND-EDIT.
// Source: vue/RuoYi-Vue3/src/components/KnowsIcon/icons/*.svg (${files.length} icons)
// Constraint: 24x24, stroke=currentColor, no style/foreignObject/script/external href/id.

export const KNOWS_ICON_NAMES = ${JSON.stringify(Object.keys(icons).sort())} as const

export type KnowsIconName = typeof KNOWS_ICON_NAMES[number]

export const knowsIconBodies: Record<KnowsIconName, string> = {
${entries.join(',\n')}
}

export function getKnowsIconBody(name: string): string {
  if (Object.prototype.hasOwnProperty.call(knowsIconBodies, name)) {
    return knowsIconBodies[name as KnowsIconName]
  }
  return ''
}
`

fs.mkdirSync(path.dirname(outTs), { recursive: true })
fs.writeFileSync(outTs, content, 'utf8')
console.log(`[sync-knows-icons] wrote ${path.relative(root, outTs)} (${files.length} icons)`)
