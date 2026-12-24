package com.ruoyi.knows.service.rag;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 向量编解码工具（方案A）
 * float[] ↔ byte[]（DB longblob）互转 + L2 归一化 + embedding 入参超长截断。
 * 写入端归一化为单位向量、查询端同法归一化 query ⇒ 点积即余弦相似度（省去查询端除模）。
 *
 * @author 太馨元
 */
public final class VectorCodec {

    /** embedding 模型入参长度防御上限（text-embedding-v3 超长会 400） */
    public static final int MAX_EMBED_INPUT_CHARS = 3000;

    private VectorCodec() {
    }

    /** float[] → 小端序 byte[]（入库 longblob） */
    public static byte[] toBytes(float[] v) {
        if (v == null) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.allocate(v.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float f : v) {
            buf.putFloat(f);
        }
        return buf.array();
    }

    /** byte[] → float[]（与 toBytes 对称；非 4 字节对齐或空返回 null） */
    public static float[] toFloats(byte[] b) {
        if (b == null || b.length == 0 || b.length % Float.BYTES != 0) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        float[] v = new float[b.length / Float.BYTES];
        for (int i = 0; i < v.length; i++) {
            v[i] = buf.getFloat();
        }
        return v;
    }

    /** L2 归一化；范数≈0 时原样返回（防除零） */
    public static float[] normalize(float[] v) {
        if (v == null) {
            return null;
        }
        double sum = 0;
        for (float f : v) {
            sum += (double) f * f;
        }
        double norm = Math.sqrt(sum);
        if (norm < 1e-9) {
            return v;
        }
        float[] u = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            u[i] = (float) (v[i] / norm);
        }
        return u;
    }

    /** 超长文本截断（embedding 入参上限保护） */
    public static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_EMBED_INPUT_CHARS
                ? text
                : text.substring(0, MAX_EMBED_INPUT_CHARS);
    }
}
