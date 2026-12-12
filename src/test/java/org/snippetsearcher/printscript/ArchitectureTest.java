package org.snippetsearcher.printscript;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.properties.CanBeAnnotated.Predicates.annotatedWith;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.CompositeArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;
import java.util.stream.Stream;
import org.snippetsearcher.printscript.messaging.MessageHandler;
import org.springframework.data.repository.Repository;

/**
 * The rules that keep the service a modular monolith split by domain. Each one says in {@code
 * because} why it exists, so a failing build explains itself. The README ("Arquitectura") lists
 * them too.
 */
@AnalyzeClasses(
    packagesOf = Application.class,
    importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

  private static final String ROOT = "org.snippetsearcher.printscript";

  /**
   * Domain features ({@code feature/}): each one is entered by HTTP ({@code api/}), by events
   * ({@code messaging/}), both, or at startup ({@code parserrelease}), and talks to PrintScript
   * through the port.
   */
  private static final List<String> FEATURES =
      List.of(
          "feature.validation",
          "feature.formatting",
          "feature.testing",
          "feature.linting",
          "feature.parserrelease",
          "feature.language",
          "feature.execution");

  /** Modules the features build on ({@code core/}). */
  private static final List<String> CORE =
      List.of("core.language", "core.rules", "core.storage", "core.shared");

  /**
   * Cross-cutting infrastructure that comes from the template, and the adapters to other services
   * ({@code infrastructure/assets}: the asset service behind {@code core.storage.SourceStore}).
   */
  private static final List<String> INFRASTRUCTURE =
      List.of(
          "infrastructure.auth",
          "infrastructure.observability",
          "infrastructure.http",
          "infrastructure.assets");

  /**
   * Redis Streams plumbing (#8, {@code messaging/}): the consumer, the dispatcher and the outbox.
   * Features build on it (their handlers implement {@code MessageHandler} and publish with {@code
   * EventPublisher}), so it is not infrastructure they must stay away from.
   */
  private static final String EVENTS = "messaging";

  @ArchTest
  static final ArchRule ONLY_LANGUAGE_DEPENDS_ON_PRINTSCRIPT =
      noClasses()
          .that()
          .resideOutsideOfPackage(module("core.language"))
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.printscript..")
          .because(
              "PrintScript stays behind the LanguageEngine port: changing or upgrading the"
                  + " language touches core/language/ only");

  @ArchTest
  static final ArchRule FEATURES_DO_NOT_DEPEND_ON_EACH_OTHER =
      CompositeArchRule.of(
              FEATURES.stream()
                  .map(
                      feature ->
                          noClasses()
                              .that()
                              .resideInAPackage(module(feature))
                              .should()
                              .dependOnClassesThat()
                              .resideInAnyPackage(
                                  FEATURES.stream()
                                      .filter(other -> !other.equals(feature))
                                      .map(ArchitectureTest::module)
                                      .toArray(String[]::new)))
                  .toList())
          .as("features should not depend on each other")
          .because(
              "validation, formatting, testing, linting, parserrelease and language are independent"
                  + " features: one can change or be removed without touching the others; what they"
                  + " share goes to core/language/ or core/rules/");

  @ArchTest
  static final ArchRule ONLY_RULES_TOUCHES_ITS_PERSISTENCE =
      noClasses()
          .that()
          .resideOutsideOfPackage(module("core.rules"))
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName(ROOT + ".core.rules.UserRuleRepository")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(ROOT + ".core.rules.UserRule")
          .because(
              "core/rules/ owns how user rules are stored; other modules go through RulesService, so"
                  + " the table can change without breaking them");

  @ArchTest
  static final ArchRule CONTROLLERS_DO_NOT_USE_REPOSITORIES =
      noClasses()
          .that()
          .haveSimpleNameEndingWith("Controller")
          .should()
          .dependOnClassesThat(
              assignableTo(Repository.class)
                  .or(annotatedWith(org.springframework.stereotype.Repository.class)))
          .because(
              "a controller only translates HTTP; persistence goes through a service, where the"
                  + " business rules and transactions live");

  @ArchTest
  static final ArchRule DOMAIN_DOES_NOT_DEPEND_ON_INFRASTRUCTURE =
      noClasses()
          .that()
          .resideInAnyPackage(modules(Stream.concat(FEATURES.stream(), CORE.stream()).toList()))
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(modules(INFRASTRUCTURE))
          .because(
              "infrastructure/ (auth, observability, http, assets) is wired in by configuration"
                  + " (filters, interceptors, beans behind core ports): the domain gets the user"
                  + " and the correlation id from Spring, not from them");

  @ArchTest
  static final ArchRule EVENTS_DOES_NOT_DEPEND_ON_OTHER_MODULES =
      noClasses()
          .that()
          .resideInAPackage(module(EVENTS))
          .should()
          .dependOnClassesThat()
          .resideInAnyPackage(
              modules(Stream.of(FEATURES, CORE, INFRASTRUCTURE).flatMap(List::stream).toList()))
          .because(
              "messaging/ is generic plumbing (streams, retries, outbox): the handlers in each module"
                  + " depend on it, never the other way around");

  @ArchTest
  static final ArchRule HANDLERS_USE_SERVICES_NOT_OTHER_MODULES_REPOSITORIES =
      classes()
          .that()
          .implement(MessageHandler.class)
          .should(notDependOnRepositoriesOfOtherModules())
          .allowEmptyShould(false)
          .because(
              "a message handler, like a controller, is an entry point: it uses the domain"
                  + " services of other modules, which own their tables and transactions");

  @ArchTest
  static final ArchRule EVERY_CLASS_BELONGS_TO_A_KNOWN_MODULE =
      classes()
          .should()
          .resideInAnyPackage(
              Stream.concat(
                      Stream.of(ROOT),
                      Stream.of(FEATURES, CORE, INFRASTRUCTURE, List.of(EVENTS))
                          .flatMap(List::stream)
                          .map(ArchitectureTest::module))
                  .toArray(String[]::new))
          .because(
              "a new package forces a decision on where it goes: add it to a list in"
                  + " ArchitectureTest and give it its rules");

  private static ArchCondition<JavaClass> notDependOnRepositoriesOfOtherModules() {
    return new ArchCondition<>("not depend on repositories of other modules") {
      @Override
      public void check(JavaClass handler, ConditionEvents events) {
        for (Dependency dependency : handler.getDirectDependenciesFromSelf()) {
          JavaClass target = dependency.getTargetClass();
          boolean repository =
              target.isAssignableTo(Repository.class)
                  || target.isAnnotatedWith(org.springframework.stereotype.Repository.class);
          if (repository && !moduleOf(target).equals(moduleOf(handler))) {
            events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription()));
          }
        }
      }
    };
  }

  /**
   * The module a class belongs to: {@code feature.formatting} for {@code
   * ...printscript.feature.formatting.messaging.Y}, {@code messaging} for {@code
   * ...printscript.messaging.Y}, and the empty string for the root package.
   */
  private static String moduleOf(JavaClass javaClass) {
    String pkg = javaClass.getPackageName();
    return Stream.of(FEATURES, CORE, INFRASTRUCTURE, List.of(EVENTS))
        .flatMap(List::stream)
        .filter(name -> pkg.equals(ROOT + "." + name) || pkg.startsWith(ROOT + "." + name + "."))
        .findFirst()
        .orElse("");
  }

  private static String module(String name) {
    return ROOT + "." + name + "..";
  }

  private static String[] modules(List<String> names) {
    return names.stream().map(ArchitectureTest::module).toArray(String[]::new);
  }
}
