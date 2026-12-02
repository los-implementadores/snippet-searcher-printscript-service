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
import org.snippetsearcher.printscript.events.MessageHandler;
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

  /** Domain features: each one owns an endpoint and talks to PrintScript through the port. */
  private static final List<String> FEATURES =
      List.of("validation", "formatting", "testing", "linting");

  /** Modules the features build on. */
  private static final List<String> CORE = List.of("language", "rules", "storage", "shared");

  /**
   * Cross-cutting infrastructure that comes from the template, and the adapters to other services
   * ({@code assets}: the asset service behind {@code storage.SourceStore}).
   */
  private static final List<String> INFRASTRUCTURE =
      List.of("auth", "observability", "http", "assets");

  /**
   * Redis Streams plumbing (#8): the consumer, the dispatcher and the outbox. Features build on it
   * (their handlers implement {@code MessageHandler} and publish with {@code EventPublisher}), so
   * it is not infrastructure they must stay away from.
   */
  private static final String EVENTS = "events";

  @ArchTest
  static final ArchRule ONLY_LANGUAGE_DEPENDS_ON_PRINTSCRIPT =
      noClasses()
          .that()
          .resideOutsideOfPackage(module("language"))
          .should()
          .dependOnClassesThat()
          .resideInAPackage("org.printscript..")
          .because(
              "PrintScript stays behind the LanguageEngine port: changing or upgrading the"
                  + " language touches language/ only");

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
              "validation, formatting, testing and linting are independent features: one can change or be"
                  + " removed without touching the others; what they share goes to language/ or"
                  + " rules/");

  @ArchTest
  static final ArchRule ONLY_RULES_TOUCHES_ITS_PERSISTENCE =
      noClasses()
          .that()
          .resideOutsideOfPackage(module("rules"))
          .should()
          .dependOnClassesThat()
          .haveFullyQualifiedName(ROOT + ".rules.UserRuleRepository")
          .orShould()
          .dependOnClassesThat()
          .haveFullyQualifiedName(ROOT + ".rules.UserRule")
          .because(
              "rules/ owns how user rules are stored; other modules go through RulesService, so"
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
              "auth, observability and http are wired in by configuration (filters, interceptors):"
                  + " the domain gets the user and the correlation id from Spring, not from them");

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
              "events/ is generic plumbing (streams, retries, outbox): the handlers in each module"
                  + " depend on it, never the other way around");

  @ArchTest
  static final ArchRule HANDLERS_USE_SERVICES_NOT_OTHER_MODULES_REPOSITORIES =
      classes()
          .that()
          .implement(MessageHandler.class)
          .should(notDependOnRepositoriesOfOtherModules())
          .allowEmptyShould(true)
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

  /** The first package below the root: {@code rules} for {@code ...printscript.rules.x.Y}. */
  private static String moduleOf(JavaClass javaClass) {
    String relative =
        javaClass
            .getPackageName()
            .substring(Math.min(javaClass.getPackageName().length(), ROOT.length() + 1));
    int dot = relative.indexOf('.');
    return dot < 0 ? relative : relative.substring(0, dot);
  }

  private static String module(String name) {
    return ROOT + "." + name + "..";
  }

  private static String[] modules(List<String> names) {
    return names.stream().map(ArchitectureTest::module).toArray(String[]::new);
  }
}
