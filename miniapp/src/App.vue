<script setup lang="ts">
import { onLaunch, onShow, onHide } from '@dcloudio/uni-app'

onLaunch(() => {
  // M4 Step 0: app shell only. Auth bootstrap wired in S1.
})

onShow(() => {
  // S2: resume turn polling when needed.
})

onHide(() => {
  // S2: pause turn polling timers.
})
</script>

<style>
@import './styles/tokens.css';
@import './styles/apple-minimal.css';
</style>
