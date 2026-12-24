package com.ruoyi.knows.service.rag;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * L1 零库单测：VectorCodec（float[]/byte[] 编解码、L2 归一化与超长截断）
 */
class VectorCodecTest {

    @Test
    void toBytesAndToFloatsRoundTripAccurately() {
        float[] origin = new float[]{0.25f, -1.5f, 3.14159f, 0.0f};
        byte[] bytes = VectorCodec.toBytes(origin);

        assertThat(bytes).hasSize(origin.length * Float.BYTES);
        assertThat(VectorCodec.toFloats(bytes)).containsExactly(origin);
    }

    @Test
    void handlesNullEmptyAndMisalignedBytes() {
        assertThat(VectorCodec.toBytes(null)).isNull();
        assertThat(VectorCodec.toFloats(null)).isNull();
        assertThat(VectorCodec.toFloats(new byte[0])).isNull();
        assertThat(VectorCodec.toFloats(new byte[]{1, 2, 3})).isNull();
    }

    @Test
    void normalizeProducesUnitVectorAndProtectsZeroVector() {
        float[] normalized = VectorCodec.normalize(new float[]{3.0f, 4.0f});
        assertThat(normalized[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(normalized[1]).isCloseTo(0.8f, within(1e-6f));

        float[] zero = new float[]{0.0f, 0.0f};
        assertThat(VectorCodec.normalize(zero)).isSameAs(zero);
        assertThat(VectorCodec.normalize(null)).isNull();
    }

    @Test
    void truncateRespectsMaxEmbedInputChars() {
        assertThat(VectorCodec.truncate(null)).isEmpty();
        assertThat(VectorCodec.truncate("短文本")).isEqualTo("短文本");

        String exact = "a".repeat(VectorCodec.MAX_EMBED_INPUT_CHARS);
        assertThat(VectorCodec.truncate(exact)).isEqualTo(exact);

        String oversized = "b".repeat(VectorCodec.MAX_EMBED_INPUT_CHARS + 500);
        assertThat(VectorCodec.truncate(oversized)).hasSize(VectorCodec.MAX_EMBED_INPUT_CHARS);
    }
}
