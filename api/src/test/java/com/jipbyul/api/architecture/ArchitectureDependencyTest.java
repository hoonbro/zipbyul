package com.jipbyul.api.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

class ArchitectureDependencyTest {

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.jipbyul.api");

    @Test
    void domainIsFrameworkAndInfrastructureIndependent() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("..domain..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "org.springframework..",
                        "jakarta..",
                        "com.fasterxml.jackson..",
                        "java.sql..",
                        "org.postgresql..",
                        "com.google.firebase..",
                        "nl.martijndwars.webpush..",
                        "..common..",
                        "..application..",
                        "..adapter..",
                        "..dto..")
                .allowEmptyShould(true);

        rule.check(classes);
    }

    @Test
    void applicationDoesNotDependOnAdaptersOrJdbc() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("..application..")
                .should().dependOnClassesThat()
                .resideInAnyPackage(
                        "..adapter..",
                        "..dto..",
                        "..common.web..",
                        "org.springframework.jdbc..",
                        "org.springframework.web..",
                        "com.fasterxml.jackson..",
                        "jakarta.servlet..",
                        "java.sql..")
                .allowEmptyShould(true);

        rule.check(classes);
    }

    @Test
    void inboundAdaptersDoNotCallOutboundAdaptersDirectly() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("..adapter.in..")
                .should().dependOnClassesThat()
                .resideInAPackage("..adapter.out..")
                .allowEmptyShould(true);

        rule.check(classes);
    }

    @Test
    void outboundAdaptersDoNotDependOnInboundOrWebInfrastructure() {
        ArchRule rule = noClasses()
                .that().resideInAPackage("..adapter.out..")
                .should().dependOnClassesThat()
                .resideInAnyPackage("..adapter.in..", "..common.web..", "org.springframework.web..")
                .allowEmptyShould(true);

        rule.check(classes);
    }

    @Test
    void featurePackagesAreFreeOfCycles() {
        slices()
                .matching("com.jipbyul.api.(*)..")
                .should().beFreeOfCycles()
                .check(classes);
    }
}
