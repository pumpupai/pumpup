package pumpup;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption.DoNotIncludeTests;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.springframework.data.repository.Repository;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*;

/// Layering: io → core → domain, never the other way around (domain → infra is fine).
@AnalyzeClasses(packages = "pumpup", importOptions = DoNotIncludeTests.class)
class ArchitectureTest {

  /// domain is the bottom layer — it may not reach up into core or io.
  @ArchTest
  static final ArchRule domainStaysBelowCoreAndIo = noClasses().that().resideInAPackage("pumpup.domain..")
      .should().dependOnClassesThat().resideInAnyPackage("pumpup.core..", "pumpup.io..");

  /// core orchestrates domain but never touches the io edge.
  @ArchTest
  static final ArchRule coreStaysBelowIo = noClasses().that().resideInAPackage("pumpup.core..")
      .should().dependOnClassesThat().resideInAPackage("pumpup.io..");

  /// domain has no AI: agent sessions and model calls live in core.
  @ArchTest
  static final ArchRule domainHasNoSpringAi = noClasses().that().resideInAPackage("pumpup.domain..")
      .should().dependOnClassesThat().resideInAPackage("org.springframework.ai..");

  /// A domain package uses only its own repositories; it reaches another package's data through that package's
  /// service.
  @ArchTest
  static final ArchRule domainUsesOwnRepositoriesOnly = classes().that().resideInAPackage("pumpup.domain..")
      .should(useOwnRepositoriesOnly());

  /// Violated by each dependency on a repository in another domain package.
  private static ArchCondition<JavaClass> useOwnRepositoriesOnly() {
    return new ArchCondition<>("use only the repositories of its own domain package") {
      @Override
      public void check(JavaClass clazz, ConditionEvents events) {
        var own = mkDomainPackage(clazz);
        // domain.common holds the base repository every repository extends
        clazz.getDirectDependenciesFromSelf().stream()
            .filter(d -> d.getTargetClass().isAssignableTo(Repository.class))
            .filter(d -> d.getTargetClass().getPackageName().startsWith("pumpup.domain."))
            .filter(d -> !mkDomainPackage(d.getTargetClass()).equals("common"))
            .filter(d -> !mkDomainPackage(d.getTargetClass()).equals(own))
            .forEach(d -> events.add(SimpleConditionEvent.violated(d, d.getDescription())));
      }
    };
  }

  /// The `x` of a class in `pumpup.domain.x`.
  private static String mkDomainPackage(JavaClass clazz) {
    return clazz.getPackageName().split("\\.")[2];
  }
}
