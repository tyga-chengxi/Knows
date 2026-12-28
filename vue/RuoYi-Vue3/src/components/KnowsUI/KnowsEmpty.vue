<template>
  <div v-bind="$attrs" class="knows-ui-empty">
    <KnowsIcon v-if="icon" :name="icon" :size="24" class="knows-ui-empty__icon" />
    <h3 v-if="title" class="knows-ui-empty__title">{{ title }}</h3>
    <p v-if="description" class="knows-ui-empty__desc">{{ description }}</p>
    <div v-if="$slots.default" class="knows-ui-empty__extra">
      <slot />
    </div>
    <div v-if="$slots.action" class="knows-ui-empty__action">
      <slot name="action" />
    </div>
  </div>
</template>

<script setup>
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineOptions({ name: 'KnowsEmpty', inheritAttrs: false })

defineProps({
  icon: { type: String, default: 'file-text' },
  title: { type: String, default: '' },
  description: { type: String, default: '' }
})
</script>
