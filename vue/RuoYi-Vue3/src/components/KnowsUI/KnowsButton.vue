<template>
  <el-button
    v-bind="$attrs"
    class="knows-ui-button"
    :class="`knows-ui-button--${size}`"
    :type="elType"
    :text="isText"
    :loading="loading"
    :disabled="disabled"
    :plain="plain"
    :round="round"
  >
    <template v-if="$slots.icon || icon" #icon>
      <slot v-if="$slots.icon" name="icon" />
      <KnowsIcon v-else :name="icon" :size="iconSize" />
    </template>
    <slot />
    <template v-if="$slots.loading" #loading>
      <slot name="loading" />
    </template>
  </el-button>
</template>

<script setup>
import { computed } from 'vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineOptions({ name: 'KnowsButton', inheritAttrs: false })

const props = defineProps({
  type: { type: String, default: 'default' },
  size: {
    type: String,
    default: 'md',
    validator: (value) => ['sm', 'md', 'lg'].includes(value)
  },
  loading: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
  plain: { type: Boolean, default: false },
  round: { type: Boolean, default: false },
  icon: { type: String, default: '' }
})

const elType = computed(() => (props.type === 'text' ? '' : props.type))
const isText = computed(() => props.type === 'text')
const iconSize = computed(() => ({ sm: 14, md: 16, lg: 18 }[props.size] || 16))
</script>
