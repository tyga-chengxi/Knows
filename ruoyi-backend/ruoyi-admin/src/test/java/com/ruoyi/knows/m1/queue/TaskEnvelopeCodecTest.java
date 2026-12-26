package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.queue.TaskEnvelope;
import com.ruoyi.knows.queue.TaskEnvelopeCodec;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskTypes;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L1 零库单测：TaskEnvelopeCodec（JSON 与 Stream 字段双向编解码、畸形消息永久失败）。
 */
class TaskEnvelopeCodecTest {

    private final TaskEnvelopeCodec codec = new TaskEnvelopeCodec();

    @Test
    void jsonAndStreamFieldsRoundTripPreservesEnvelopeOnly() {
        TaskEnvelope origin = new TaskEnvelope(1024L, "resume-analysis:99",
                TaskTypes.RESUME_ANALYSIS, "trace-abc-01", 2);

        String json = codec.encode(origin);
        assertThat(json).doesNotContain("\n").doesNotContain("\r");
        assertThat(codec.decode(json)).isEqualTo(origin);

        Map<String, String> fields = codec.toStreamFields(origin);
        assertThat(fields).containsOnlyKeys("taskId", "taskKey", "taskType", "traceId", "attemptNo");
        assertThat(codec.decode(fields)).isEqualTo(origin);

        assertThat(codec.decode(Map.of("payload", json))).isEqualTo(origin);
        assertThat(codec.decode(Map.of("envelope", json))).isEqualTo(origin);
    }

    @Test
    void malformedJsonOrFieldsThrowTaskPermanentException() {
        assertThatThrownBy(() -> codec.decode((String) null))
                .isInstanceOf(TaskPermanentException.class);
        assertThatThrownBy(() -> codec.decode("   "))
                .isInstanceOf(TaskPermanentException.class);
        assertThatThrownBy(() -> codec.decode("{not-json"))
                .isInstanceOf(TaskPermanentException.class);
        assertThatThrownBy(() -> codec.decode(Map.of()))
                .isInstanceOf(TaskPermanentException.class);
        assertThatThrownBy(() -> codec.decode(Map.of(
                "taskId", "not-a-number",
                "taskKey", "k1",
                "taskType", TaskTypes.RESUME_ANALYSIS)))
                .isInstanceOf(TaskPermanentException.class);
        assertThatThrownBy(() -> codec.decode(Map.of(
                "taskId", "0",
                "taskKey", "k1",
                "taskType", TaskTypes.RESUME_ANALYSIS)))
                .isInstanceOf(TaskPermanentException.class);
        assertThatThrownBy(() -> codec.decode(Map.of(
                "taskId", "12",
                "taskType", TaskTypes.RESUME_ANALYSIS)))
                .isInstanceOf(TaskPermanentException.class);
    }
}
