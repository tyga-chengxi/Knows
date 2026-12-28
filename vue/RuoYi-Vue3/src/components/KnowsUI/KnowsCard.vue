<template>
  <component
    :is="tag"
    v-bind="$attrs"
    class="knows-ui-card"
    :class="[`knows-ui-card--pad-${padding}`, { 'is-interactive': interactive }]"
  >
    <header v-if="$slots.header" class="knows-ui-card__header">
      <slot name="header" />
    </header>
    <div v-if="$slots.default" class="knows-ui-card__body">
      <slot />
    </div>
    <footer v-if="$slots.footer" class="knows-ui-card__footer">
      <slot name="footer" />
    </footer>
  </component>
</template>

<script setup>
defineOptions({ name: 'KnowsCard', inheritAttrs: false })

defineProps({
  padding: {
    type: String,
    default: 'md',
    validator: (value) => ['none', 'sm', 'md', 'lg'].includes(value)
  },
  interactive: { type: Boolean, default: false },
  tag: { type: [String, Object], default: 'section' }
})
</script>
