import request from '@/utils/request'
import { API_ENDPOINTS, buildApiPath } from '@knows/contracts/api-paths'

/** 查询指定日期区间的 AI 成本与 Token 用量汇总（需 knows:ai:usage:list） */
export function getAiUsageSummary(params) {
  return request({
    url: API_ENDPOINTS.getAiUsageSummary.path,
    method: API_ENDPOINTS.getAiUsageSummary.method.toLowerCase(),
    params
  })
}

/** 分页查询知识文档异步入库状态列表（需 knows:knowledge:list） */
export function listKnowledgeDocuments(params) {
  return request({
    url: API_ENDPOINTS.listKnowledgeDocuments.path,
    method: API_ENDPOINTS.listKnowledgeDocuments.method.toLowerCase(),
    params
  })
}

/** 重试单篇失败/待处理知识文档的异步入库（需 knows:knowledge:edit） */
export function retryKnowledgeDocument(docId) {
  return request({
    url: buildApiPath(API_ENDPOINTS.retryKnowledgeDocument.path, { docId }),
    method: API_ENDPOINTS.retryKnowledgeDocument.method.toLowerCase()
  })
}

/** 手动触发一次 MySQL-Qdrant 向量对账（需 knows:rag:reconcile） */
export function reconcileRagIndex() {
  return request({
    url: API_ENDPOINTS.reconcileRagIndex.path,
    method: API_ENDPOINTS.reconcileRagIndex.method.toLowerCase(),
    timeout: 60000
  })
}
