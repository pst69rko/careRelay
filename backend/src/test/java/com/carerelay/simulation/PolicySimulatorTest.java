package com.carerelay.simulation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PolicySimulatorTest {
    @Test
    void sameSeedSameResultAndWaitlistBeatsPublicOnly() {
        PolicySimulator sim = new PolicySimulator();
        PolicySimulator.Result a = sim.run(PolicySimulator.Params.defaults());
        PolicySimulator.Result b = sim.run(PolicySimulator.Params.defaults());
        assertThat(a).isEqualTo(b);
        assertThat(a.policies()).hasSize(3);
        var publicOnly = a.policies().get(0);
        var offer15 = a.policies().get(2);
        assertThat(publicOnly.cancellations()).isPositive().isEqualTo(offer15.cancellations());
        assertThat(publicOnly.offers()).isZero();
        assertThat(offer15.recoveryRate()).isGreaterThan(publicOnly.recoveryRate());
    }
}
