package io.llmmatrix.platform.retrieval;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class Termination016Test {
    @Test void onlyKnownFailureCodesAreRecorded() {
        assertThat(HarnessStore.failureReason("FAILED","MODEL_LIMIT")).isEqualTo("MODEL_LIMIT");
        assertThat(HarnessStore.failureReason("FAILED","private details")).isEqualTo("FAILED");
        assertThat(HarnessStore.failureReason("FAILED",null)).isEqualTo("FAILED");
        assertThat(HarnessStore.failureReason("CANCELLED","PLATFORM_ERROR")).isEqualTo("CANCELLED");
    }
}
