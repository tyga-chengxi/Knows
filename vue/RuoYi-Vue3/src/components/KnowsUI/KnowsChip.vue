<template>
  <component
    :is="rootTag"
    v-bind="$attrs"
    class="knows-ui-chip"
    :class="[`knows-ui-chip--${tone}`, `knows-ui-chip--${size}`]"
    :type="as === 'button' ? 'button' : undefined"
  >
    <slot v-if="$slots.icon" name="icon" />
    <KnowsIcon v-else-if="icon" :name="icon" :size="iconSize" />
    <span v-if="$slots.default" class="knows-ui-chip__label">
      <slot />
    </span>
  </component>
</template>

<script setup>
import { computed } from 'vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineOptions({ name: 'KnowsChip', inheritAttrs: false })

const props = defineProps({
  as: {
    type: String,
    default: 'span',
    validator: (value) => ['span', 'button'].includes(value)
  },
  tone: {
    type: String,
    default: 'neutral',
    validator: (value) => ['neutral', 'primary', 'success', 'warning', 'danger', 'info', 'accent'].includes(value)
  },
  size: {
    type: String,
    default: 'md',
    validator: (value) => ['sm', 'md'].includes(value)
  },
  icon: { type: String, default: '' }
})

const rootTag = computed(() => (props.as === 'button' ? 'button' : 'span'))
const iconSize = computed(() => (props.size === 'sm' ? 14 : 16))
</script>
