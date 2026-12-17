package com.carerelay;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.docs.Documenter;

/**
 * Spring Modulith: each direct sub-package of com.carerelay is an application module. verify() fails the build
 * on a dependency cycle between modules or on use of another module's internal (non-exposed) types.
 * The documenter writes C4 component diagrams and module canvases to target/spring-modulith-docs.
 */
class ModularityTest {
    static final ApplicationModules MODULES = ApplicationModules.of(CareRelayApplication.class);

    @Test
    void modulesRespectTheirBoundaries() {
        MODULES.verify();
    }

    @Test
    void writeModuleDocumentation() {
        new Documenter(MODULES).writeDocumentation();
    }
}
