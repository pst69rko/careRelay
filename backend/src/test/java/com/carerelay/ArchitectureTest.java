package com.carerelay;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Module rules (spec section 11): modules talk through services, never another module's repositories. */
@AnalyzeClasses(packages = "com.carerelay", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule directoryRepositoriesStayInDirectory = noClasses()
            .that().resideOutsideOfPackage("com.carerelay.directory..")
            .should().dependOnClassesThat(JavaClass.Predicates.resideInAPackage("com.carerelay.directory..")
                    .and(JavaClass.Predicates.simpleNameEndingWith("Repository")));

    @ArchTest
    static final ArchRule commonDependsOnNoBusinessModule = noClasses()
            .that().resideInAPackage("com.carerelay.common..")
            .should().dependOnClassesThat().resideInAnyPackage("com.carerelay.identity..",
                    "com.carerelay.directory..", "com.carerelay.availability..", "com.carerelay.booking..",
                    "com.carerelay.demo..", "com.carerelay.waitlist..", "com.carerelay.disruption..",
                    "com.carerelay.delivery..", "com.carerelay.reporting..", "com.carerelay.walkin..",
                    "com.carerelay.live..", "com.carerelay.simulation..", "com.carerelay.whatsapp..",
                    "com.carerelay.patients..", "com.carerelay.billing..", "com.carerelay.onboarding..",
                    "com.carerelay.discovery..");

    /**
     * Only the booking module writes slots, reservations and visits (spec 11, "only the booking service converts an
     * active hold to a visit"). Other modules call BookingService and listen to its events; they never use its
     * lock-taking store, its command template or the visit state machine directly.
     */
    @ArchTest
    static final ArchRule onlyBookingUsesBookingInternals = noClasses()
            .that().resideOutsideOfPackage("com.carerelay.booking..")
            .should().dependOnClassesThat().haveFullyQualifiedName("com.carerelay.booking.BookingStore")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("com.carerelay.booking.BookingCommand")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("com.carerelay.booking.VisitState")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("com.carerelay.booking.VisitTransitionService");

    /** The recovery engine is pure Java (ADR 0006): no Spring, no SQL, no servlet API, no clock lookups. */
    @ArchTest
    static final ArchRule recoveryEngineIsPure = noClasses()
            .that().resideInAPackage("com.carerelay.waitlist.engine..")
            .and().doNotHaveSimpleName("package-info")
            .should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "java.sql..", "jakarta..",
                    "com.carerelay.common..");

    /** Time always comes from the injected Clock, so the demo clock and tests can move it. */
    @ArchTest
    static final ArchRule noSystemTimeInBusinessCode = noClasses()
            .that().resideInAPackage("com.carerelay..")
            .and().resideOutsideOfPackage("com.carerelay.common.time..")
            .and().doNotHaveSimpleName("Auditable") // JPA row timestamps are wall-clock by design
            .should().callMethod(java.time.Instant.class, "now")
            .orShould().callMethod(java.time.LocalDate.class, "now")
            .orShould().callMethod(java.time.LocalDateTime.class, "now");

    /** Ports and adapters (ADR 0011): only the whatsapp module knows which provider sends the messages. */
    @ArchTest
    static final ArchRule nobodyDependsOnWhatsApp = noClasses()
            .that().resideOutsideOfPackage("com.carerelay.whatsapp..")
            .should().dependOnClassesThat().resideInAPackage("com.carerelay.whatsapp..");
}
