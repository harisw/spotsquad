package com.hiddenobject;

import com.hiddenobject.catalog.importer.BundleFiles;
import com.hiddenobject.catalog.importer.InvalidBundleException;
import com.hiddenobject.catalog.importer.LevelImporter;
import com.hiddenobject.catalog.importer.PublishedLevels;
import com.hiddenobject.game.application.LevelCatalog;
import com.hiddenobject.game.domain.Difficulty;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.equivalentTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.layeredArchitecture;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/**
 * The dependency rules from docs/architecture.md, checked on the compiled classes.
 * Plain JUnit with core ArchUnit: archunit-junit5 doesn't support the JUnit 6 that Spring Boot 4 ships.
 */
class ArchitectureTest {
    private static final JavaClasses CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.hiddenobject");

    @Test
    void domainUsesOnlyTheJdk() {
        classes().that().resideInAPackage("..game.domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "..game.domain..")
                .because("the game rules must be testable and understandable without any framework, "
                        + "and must not change when we swap a library")
                .check(CLASSES);
    }

    @Test
    void applicationLayerHasNoWebPersistenceOrJsonTypes() {
        noClasses().that().resideInAPackage("..game.application..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework.web..", "org.springframework.data..", "org.springframework.orm..",
                        "org.springframework.transaction..", "jakarta.persistence..", "jakarta.servlet..",
                        "org.hibernate..", "tools.jackson..", "com.fasterxml.jackson..")
                .because("use cases describe what the game does; how requests arrive and where data "
                        + "is stored are details the adapters hide")
                .check(CLASSES);
    }

    @Test
    void adaptersDependInwardAndNotOnEachOther() {
        layeredArchitecture().consideringOnlyDependenciesInLayers()
                .layer("Domain").definedBy("..game.domain..")
                .layer("Application").definedBy("..game.application..")
                .layer("Web").definedBy("..game.web..")
                .layer("WebSocket").definedBy("..game.ws..")
                .layer("Redis").definedBy("..game.redis..")
                .layer("Catalog").definedBy("..catalog..")
                .layer("Session").definedBy("..session..")
                .layer("Curation").definedBy("..curation..")
                .whereLayer("Web").mayNotBeAccessedByAnyLayer()
                .whereLayer("WebSocket").mayNotBeAccessedByAnyLayer()
                .whereLayer("Redis").mayNotBeAccessedByAnyLayer()
                .whereLayer("Catalog").mayOnlyBeAccessedByLayers("Curation") // approving is importing
                .whereLayer("Curation").mayNotBeAccessedByAnyLayer()
                .whereLayer("Session").mayOnlyBeAccessedByLayers("Web", "WebSocket") // they read who the player is
                .because("an adapter is a replaceable detail: removing the REST API, the socket "
                        + "or Postgres must not break the core or another adapter")
                .check(CLASSES);
    }

    @Test
    void catalogSeesTheGameOnlyThroughThePortAndDomainTypes() {
        noClasses().that().resideInAPackage("com.hiddenobject.catalog..")
                .should().dependOnClassesThat(resideInAPackage("com.hiddenobject.game..")
                        .and(not(resideInAPackage("..game.domain..")))
                        .and(not(equivalentTo(LevelCatalog.class))))
                .because("the catalog only supplies levels; the game's port is the whole contract "
                        + "between the two contexts")
                .check(CLASSES);
    }

    @Test
    void curationSeesTheCatalogOnlyThroughItsImporterAndPublishedLevels() {
        noClasses().that().resideInAPackage("com.hiddenobject.curation..")
                .should().dependOnClassesThat(resideInAPackage("com.hiddenobject.catalog..")
                        .and(not(belongToAnyOf(LevelImporter.class, BundleFiles.class, InvalidBundleException.class,
                                PublishedLevels.class))))
                .because("curation decides what gets published; how the catalog stores it is the catalog's business")
                .check(CLASSES);
    }

    @Test
    void curationKnowsNothingOfTheGameButItsDifficulties() {
        noClasses().that().resideInAPackage("com.hiddenobject.curation..")
                .should().dependOnClassesThat(resideInAPackage("com.hiddenobject.game..")
                        .and(not(equivalentTo(Difficulty.class))))
                .because("making levels and playing them meet only in the catalog")
                .check(CLASSES);
    }

    @Test
    void curationsUseCasesDoNotKnowHowThePipelineIsReached() {
        noClasses().that().resideInAPackage("..curation.application..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..curation.web..", "..curation.pipeline..", "com.hiddenobject.pipeline..", "io.grpc..",
                        "com.google.protobuf..", "software.amazon..", "org.springframework.web..", "jakarta.servlet..")
                .because("gRPC, the bucket and the pages are details the adapters hide")
                .check(CLASSES);
    }

    @Test
    void packagesHaveNoCycles() {
        slices().matching("com.hiddenobject.(**)")
                .should().beFreeOfCycles()
                .because("a cycle makes two packages one unit in disguise: neither can be understood, "
                        + "tested or changed alone")
                .check(CLASSES);
    }
}
