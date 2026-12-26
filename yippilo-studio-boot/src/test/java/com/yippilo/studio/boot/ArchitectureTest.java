package com.yippilo.studio.boot;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * Enforces the module dependency table from the implementation plan and rejects module cycles.
 * Dependencies must point inward: domain ← application ← adapters/api/worker ← boot.
 */
@AnalyzeClasses(
    packages = "com.yippilo.studio",
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  @ArchTest
  static final ArchRule domainIsFrameworkFree =
      noClasses()
          .that()
          .resideInAPackage("com.yippilo.studio.domain..")
          .should()
          .dependOnClassesThat()
          .resideOutsideOfPackages("java..", "com.yippilo.studio.domain..");

  @ArchTest
  static final ArchRule applicationDependsOnlyOnDomain =
      noClasses()
          .that()
          .resideInAPackage("com.yippilo.studio.application..")
          .should()
          .dependOnClassesThat()
          .resideOutsideOfPackages(
              "java..",
              "javax.imageio..",
              "com.yippilo.studio.domain..",
              "com.yippilo.studio.application..");

  @ArchTest
  static final ArchRule adaptersDoNotDependOnTransportOrRuntime =
      noClasses()
          .that()
          .resideInAPackage("com.yippilo.studio.adapters..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "com.yippilo.studio.api..",
              "com.yippilo.studio.worker..",
              "com.yippilo.studio.boot..");

  @ArchTest
  static final ArchRule apiDoesNotDependOnAdaptersWorkerOrBoot =
      noClasses()
          .that()
          .resideInAPackage("com.yippilo.studio.api..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "com.yippilo.studio.adapters..",
              "com.yippilo.studio.worker..",
              "com.yippilo.studio.boot..");

  @ArchTest
  static final ArchRule workerDoesNotDependOnAdaptersApiOrBoot =
      noClasses()
          .that()
          .resideInAPackage("com.yippilo.studio.worker..")
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              "com.yippilo.studio.adapters..",
              "com.yippilo.studio.api..",
              "com.yippilo.studio.boot..");

  @ArchTest
  static final ArchRule noModuleCycles =
      slices().matching("com.yippilo.studio.(*)..").should().beFreeOfCycles();
}
