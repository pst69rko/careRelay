/**
 * The pure recovery engine (spec 8, ADR 0006): plain Java, no Spring, no SQL. Given snapshots (records) it returns
 * decisions (sealed interfaces), so every rule is unit-testable in milliseconds and the policy simulator can replay
 * thousands of days with the very same code.
 *
 * <p>Exposed to other modules as the Spring Modulith named interface "engine" (the simulation module uses it);
 * everything else in the waitlist module stays internal.
 */
@org.springframework.modulith.NamedInterface("engine")
package com.carerelay.waitlist.engine;
