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
                    "com.carerelay.demo..");

    @ArchTest
    static final ArchRule onlyBookingTouchesAppointmentsInBooking = noClasses()
            .that().resideOutsideOfPackage("com.carerelay.booking..")
            .should().dependOnClassesThat().resideInAPackage("com.carerelay.booking..");
}
