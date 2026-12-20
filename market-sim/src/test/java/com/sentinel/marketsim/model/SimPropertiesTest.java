package com.sentinel.marketsim.model;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.Test;

class SimPropertiesTest {

    @Test
    void rejectsNonsenseConfiguration() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SimProperties(true, 0, 5, List.of("A"), 0.3, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new SimProperties(true, 10, 1, List.of("A"), 0.3, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new SimProperties(true, 10, 5, List.of(), 0.3, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> new SimProperties(true, 10, 5, List.of("A"), 1.5, 1));
    }
}
