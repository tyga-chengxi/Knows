<template>
  <image
    v-if="src"
    class="knows-icon"
    :src="src"
    :style="iconStyle"
    :mode="'aspectFit'"
    :aria-label="label || undefined"
    :aria-hidden="label ? undefined : 'true'"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { getKnowsIconBody } from './icons'

defineOptions({ name: 'KnowsIcon' })

const props = withDefaults(defineProps<{
  name: string
  size?: number | string
  strokeWidth?: number | string
  color?: string
  label?: string
}>(), {
  size: 40,
  strokeWidth: 1.75,
  color: 'currentColor',
  label: ''
})

const body = computed(() => getKnowsIconBody(props.name))

const resolvedColor = computed(() => {
  const c = (props.color || '').trim()
  // Miniapp image data-URI cannot inherit currentColor; default to Knows primary-ink neutral.
  if (!c || c === 'currentColor') return '#2B3440'
  return c
})

const src = computed(() => {
  const b = body.value
  if (!b) return ''
  const stroke = resolvedColor.value.replace(/#/g, '%23')
  const sw = String(props.strokeWidth)
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="${stroke}" stroke-width="${sw}" stroke-linecap="round" stroke-linejoin="round">${b}</svg>`
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg).replace(/'/g, '%27').replace(/\(/g, '%28').replace(/\)/g, '%29')}`
})

const iconStyle = computed(() => {
  const s = typeof props.size === 'number' ? `${props.size}rpx` : String(props.size)
  return { width: s, height: s, display: 'inline-block', flexShrink: 0 }
})
</script>

<style scoped>
.knows-icon {
  vertical-align: middle;
}
</style>
