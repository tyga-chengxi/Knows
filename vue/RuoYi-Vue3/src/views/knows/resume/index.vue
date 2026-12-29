<template>
  <div class="app-container knows-page knows-theme-v2 resume-page">
    <KnowsPageHeader title="简历分析">
      <template #actions>
        <KnowsButton
          type="primary"
          icon="upload"
          class="knows-touch-target-mobile"
          v-hasPermi="['knows:resume:add']"
          @click="handleUpload"
        >上传简历</KnowsButton>
      </template>
    </KnowsPageHeader>

    <KnowsCard padding="sm" class="resume-card">
      <ResumeFilterBar
        ref="filterBarRef"
        :query-params="queryParams"
        :show-search="showSearch"
        :knows_analysis_status="knows_analysis_status"
        @query="handleQuery"
        @reset="resetQuery"
      />

      <el-row :gutter="10" class="mb8">
        <right-toolbar v-model:showSearch="showSearch" @queryTable="getList" />
      </el-row>

      <ResumeCardList
        :list="resumeList"
        :loading="loading"
        :split-tags="splitTags"
        :status-label="statusLabel"
        :status-tone="statusTone"
        @upload="handleUpload"
        @report="openReport"
        @reanalyze="openReanalyze"
        @download="handleDownload"
        @rename="openRename"
        @delete="handleDelete"
      />

      <pagination
        v-show="total > 0"
        :total="total"
        v-model:page="queryParams.pageNum"
        v-model:limit="queryParams.pageSize"
        @pagination="getList"
      />
    </KnowsCard>

    <ResumeUploadDialog
      ref="uploadDialogRef"
      v-model:open="uploadOpen"
      :loading="uploadLoading"
      :form="uploadForm"
      :career-options="careerOptions"
      @file-change="handleFileChange"
      @submit="submitUpload"
    />

    <ResumeReanalyzeDialog
      v-model:open="reanalyzeOpen"
      :loading="reanalyzeLoading"
      :form="reanalyzeForm"
      :career-options="careerOptions"
      @submit="submitReanalyze"
    />

    <ResumeRenameDialog
      v-model:open="renameOpen"
      :loading="renameLoading"
      :form="renameForm"
      @submit="submitRename"
    />

    <ResumeReportDrawer
      v-model:visible="drawerVisible"
      :loading="detailLoading"
      :detail="detail"
      :retrying="retrying"
      :rendered-report="renderedReport"
      :latest-error="latestError"
      :split-tags="splitTags"
      :format-size="formatSize"
      @download="handleDownload"
      @reanalyze="openReanalyze"
      @start-interview="startInterview"
      @retry="handleRetry"
    />
  </div>
</template>

<script setup name="KnowsResume">
import { ref } from 'vue'
import KnowsPageHeader from '@/components/KnowsUI/KnowsPageHeader.vue'
import KnowsCard from '@/components/KnowsUI/KnowsCard.vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import ResumeFilterBar from './components/ResumeFilterBar.vue'
import ResumeCardList from './components/ResumeCardList.vue'
import ResumeUploadDialog from './components/ResumeUploadDialog.vue'
import ResumeReanalyzeDialog from './components/ResumeReanalyzeDialog.vue'
import ResumeRenameDialog from './components/ResumeRenameDialog.vue'
import ResumeReportDrawer from './components/ResumeReportDrawer.vue'
import { useResumeList } from './useResumeList'

const filterBarRef = ref(null)
const uploadDialogRef = ref(null)
const {
  knows_analysis_status,
  resumeList, loading, showSearch, total, queryParams, careerOptions,
  uploadOpen, uploadLoading, uploadForm, handleUpload, handleFileChange, submitUpload,
  reanalyzeOpen, reanalyzeLoading, reanalyzeForm, openReanalyze, submitReanalyze,
  renameOpen, renameLoading, renameForm, openRename, submitRename,
  drawerVisible, detailLoading, detail, retrying, renderedReport, latestError,
  openReport, handleRetry, startInterview,
  splitTags, formatSize, statusLabel, statusTone,
  getList, handleQuery, resetQuery, handleDownload, handleDelete
} = useResumeList({ filterBarRef, uploadDialogRef })
</script>

<style scoped lang="scss">
.resume-page {
  display: flex;
  flex-direction: column;
  gap: var(--knows-space-4);
  padding: var(--knows-space-5) var(--knows-space-6);
}
.resume-card {
  --knows-ui-card-pad: var(--knows-space-3);
  :deep(.pagination-container) {
    padding-top: var(--knows-space-4);
  }
}
.mb8 {
  margin-bottom: var(--knows-space-3);
}
@media (max-width: 767px) {
  .resume-page { padding: var(--knows-space-4); }
}
</style>
