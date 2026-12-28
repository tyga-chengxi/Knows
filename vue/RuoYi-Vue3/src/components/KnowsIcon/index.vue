<template>
  <svg
    v-if="iconBody"
    v-bind="$attrs"
    class="knows-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    :stroke-width="strokeWidth"
    stroke-linecap="round"
    stroke-linejoin="round"
    :role="label ? 'img' : undefined"
    :aria-label="label || undefined"
    :aria-hidden="label ? undefined : 'true'"
    focusable="false"
    v-html="iconBody"
  />
</template>

<script setup>
import { computed, watch } from 'vue'
import { getIconBody } from './registry'

defineOptions({ name: 'KnowsIcon', inheritAttrs: false })

const props = defineProps({
  name: { type: String, required: true },
  size: { type: [Number, String], default: 18 },
  strokeWidth: { type: [Number, String], default: 1.75 },
  label: { type: String, default: '' }
})

const iconBody = computed(() => getIconBody(props.name))

watch(
  () => props.name,
  (name) => {
    if (import.meta.env.DEV && !getIconBody(name)) {
      console.warn(`[KnowsIcon] 未注册的图标：${name}`)
    }
  },
  { immediate: true }
)
</script>
