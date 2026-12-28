package com.carerelay.common.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carerelay.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PhoneNumberTest {
    @ParameterizedTest
    @ValueSource(strings = {"9876543210", "98765 43210", "09876543210", "+91 98765-43210", "0091 98765 43210", "919876543210"})
    void everyWayOfTypingItIsOneNumber(String typed) {
        assertThat(PhoneNumber.parse("n", typed).value()).isEqualTo("+919876543210");
    }

    @Test
    void refusesWhatIsNotANumber() {
        for (String s : new String[] {null, "", "12345", "hello", "+0123456789", "98765432101234567"}) {
            assertThatThrownBy(() -> PhoneNumber.parse("n", s)).isInstanceOf(ApiException.class);
        }
        assertThat(PhoneNumber.parse("n", "+44 7700 900123").value()).isEqualTo("+447700900123");
    }
}
