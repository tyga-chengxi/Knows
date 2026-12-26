package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsKnowledgeChunk;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * M2 RAG 知识切片表 Mapper（含断点续跑游标查询与对账查询）。
 */
@Mapper
public interface KnowsKnowledgeChunkMapper extends BaseMapper<KnowsKnowledgeChunk> {

    /** 按 chunk_id 游标分批读取可建索引切片（父文档须未删除且处于可入库状态） */
    List<KnowsKnowledgeChunk> selectReindexBatchAfterId(@Param("afterChunkId") Long afterChunkId,
                                                        @Param("limit") int limit);

    /** 查询全部 READY 且父文档也为 READY 的切片 ID（用于 MySQL-Qdrant 对账） */
    List<Long> selectReadyChunkIds();

    /** 统计全部 READY 且父文档也为 READY 的切片数量 */
    long countReadyChunks();

    /** 查询某文档下全部切片 ID（含已逻辑删除，供 RAG_DELETE 幂等清理 Qdrant 点） */
    List<Long> selectAllChunkIdsByDocId(@Param("docId") Long docId);

    /** 批量标记某文档下切片为 DELETED 并置逻辑删除（删除立即可见性失效） */
    int markChunksDeletedByDocId(@Param("docId") Long docId);

    /** 批量将文档当前批次切片原子置为 READY */
    int markChunksReady(@Param("docId") Long docId,
                        @Param("chunkIds") List<Long> chunkIds,
                        @Param("embeddingModel") String embeddingModel,
                        @Param("embeddingVersion") String embeddingVersion,
                        @Param("collectionName") String collectionName);

    /** 按 chunkId 列表查询归属的去重 docId 列表（对账补投缺失文档用） */
    List<Long> selectDistinctDocIdsByChunkIds(@Param("chunkIds") List<Long> chunkIds);

    /** 查询 READY 但所在集合名与当前激活集合不一致的文档 ID（对账兜底） */
    List<Long> selectMismatchedCollectionDocIds(@Param("collectionName") String collectionName,
                                                @Param("limit") int limit);
}
