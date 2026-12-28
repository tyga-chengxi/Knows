<template>
  <div v-bind="$attrs" class="knows-ui-section-title" :class="sizeClass">
    <div class="knows-ui-section-title__left">
      <component :is="headingTag" class="knows-ui-section-title__heading">
        {{ title }}
      </component>
      <span v-if="showCount" class="knows-ui-section-title__count">{{ count }}</span>
      <span v-if="$slots.default" class="knows-ui-section-title__default">
        <slot />
      </span>
    </div>
    <div v-if="$slots.extra" class="knows-ui-section-title__extra">
      <slot name="extra" />
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

defineOptions({ name: 'KnowsSectionTitle', inheritAttrs: false })

const props = defineProps({
  title: { type: String, default: '' },
  level: { type: [Number, String], default: 18 },
  count: { type: [Number, String], default: null },
  as: { type: String, default: 'h2' }
})

const headingTag = computed(() => (['h1', 'h2', 'h3', 'h4'].includes(props.as) ? props.as : 'h2'))
const sizeClass = computed(() => (Number(props.level) <= 16 || props.level === 'sm' ? 'knows-ui-section-title--16' : 'knows-ui-section-title--18'))
const showCount = computed(() => props.count !== null && props.count !== undefined && props.count !== '')
</script>
