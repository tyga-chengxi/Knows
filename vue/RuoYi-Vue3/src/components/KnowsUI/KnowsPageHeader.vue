<template>
  <header v-bind="$attrs" class="knows-ui-page-header">
    <div class="knows-ui-page-header__main">
      <div v-if="title || $slots.meta" class="knows-ui-page-header__title-row">
        <component :is="headingTag" v-if="title" class="knows-ui-page-header__title">
          {{ title }}
        </component>
        <slot name="meta" />
      </div>
      <p v-if="description" class="knows-ui-page-header__desc">{{ description }}</p>
      <div v-if="$slots.default" class="knows-ui-page-header__content">
        <slot />
      </div>
    </div>
    <div v-if="$slots.actions" class="knows-ui-page-header__actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<script setup>
import { computed } from 'vue'

defineOptions({ name: 'KnowsPageHeader', inheritAttrs: false })

const props = defineProps({
  title: { type: String, default: '' },
  description: { type: String, default: '' },
  as: { type: String, default: 'h1' }
})

const headingTag = computed(() => (['h1', 'h2', 'h3'].includes(props.as) ? props.as : 'h1'))
</script>
