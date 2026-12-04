package com.sadafm.livecommunication;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.core.importer.Location;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.micronaut.http.annotation.Controller;
import io.micronaut.security.annotation.Secured;
import jakarta.inject.Inject;

import java.util.Arrays;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

/**
 * Feature packages (room, participant, stage, chat, presence, media, notification) each hold their own layers; {@code shared} holds what
 * every feature uses. Within a feature the layering is web -> service -> repository / integration -> domain, nothing reaches upwards, and
 * other features see only service interfaces, DTOs, domain types and events, never a controller or an implementation.
 */
@AnalyzeClasses(packages = "com.sadafm.livecommunication", importOptions = {ImportOption.DoNotIncludeTests.class, ArchitectureTest.OurCodeOnly.class})
class ArchitectureTest {

    /** Micronaut generates classes ({@code $X$Definition}, ...) beside ours at compile time; the rules are about what we wrote. */
    static final class OurCodeOnly implements ImportOption {
        @Override
        public boolean includes(Location location) {
            return !location.contains("$");
        }
    }

    private static final String ROOT = "com.sadafm.livecommunication.";
    private static final String[] FEATURES = {"room", "participant", "stage", "chat", "presence", "media", "notification"};
    private static final String CONTROLLER = "..web..";
    private static final String INTEGRATION = "..integration..";
    private static final String DTO = "..dto..";
    private static final String SERVICE = "..service..";
    private static final String SERVICE_IMPL = "..service.impl..";
    private static final String REPOSITORY = "..repository..";
    private static final String INTEGRATION_IMPL = "..integration.impl..";
    private static final String DOMAIN = "..domain..";

    @ArchTest
    static final ArchRule feature_layout = classes().that().doNotHaveSimpleName("LiveCommunicationApplication")
            .should().resideInAnyPackage(featurePackages("room", "participant", "stage", "chat", "presence", "media", "notification", "shared"));

    @ArchTest
    static final ArchRule shared_has_no_feature_dependencies = noClasses().that().resideInAPackage(ROOT + "shared..")
            .should().dependOnClassesThat().resideInAnyPackage(featurePackages(FEATURES));

    @ArchTest
    static final ArchRule features_expose_no_controllers_or_implementations = noClasses()
            .that().resideOutsideOfPackages(featurePackages(FEATURES))
            .or().resideInAnyPackage(ROOT + "shared..")
            .should().dependOnClassesThat().resideInAnyPackage(CONTROLLER, SERVICE_IMPL, INTEGRATION_IMPL);

    @ArchTest
    static final ArchRule features_do_not_reach_into_each_others_controllers_or_implementations = noClasses()
            .that().resideInAnyPackage(featurePackages(FEATURES))
            .should(dependOnAnotherFeature(CONTROLLER, SERVICE_IMPL, INTEGRATION_IMPL));

    @ArchTest
    static final ArchRule controllers_use_services_not_repositories_or_integrations = noClasses()
            .that().resideInAPackage(CONTROLLER)
            .should().dependOnClassesThat().resideInAnyPackage(REPOSITORY, INTEGRATION)
            .orShould().dependOnClassesThat().haveSimpleNameEndingWith("Validator");

    @ArchTest
    static final ArchRule validators_only_look_at_the_domain_and_never_back_into_services = noClasses()
            .that().haveSimpleNameEndingWith("Validator").or().haveSimpleNameEndingWith("ValidatorImpl")
            .should().dependOnClassesThat().resideInAnyPackage(CONTROLLER, INTEGRATION, DTO)
            .orShould().dependOnClassesThat().haveNameMatching(".*\\.\\w+Service(Impl)?");

    @ArchTest
    static final ArchRule services_do_not_use_controllers = noClasses()
            .that().resideInAPackage(SERVICE)
            .should().dependOnClassesThat().resideInAPackage(CONTROLLER);

    @ArchTest
    static final ArchRule repositories_do_not_use_upper_layers = noClasses()
            .that().resideInAPackage(REPOSITORY)
            .should().dependOnClassesThat().resideInAnyPackage(SERVICE, CONTROLLER, INTEGRATION, DTO);

    @ArchTest
    static final ArchRule repositories_do_not_depend_on_http_errors = noClasses()
            .that().resideInAPackage(REPOSITORY)
            .should().dependOnClassesThat().resideInAnyPackage("io.micronaut.http..", "org.zalando.problem..");

    @ArchTest
    static final ArchRule repositories_do_not_translate_problem_types = noClasses()
            .that().resideInAPackage(REPOSITORY)
            .should().dependOnClassesThat().haveNameMatching("\\Q" + ROOT + "shared.config.ProblemType\\E");

    @ArchTest
    static final ArchRule the_gateway_is_a_passive_client_of_the_media_server = noClasses()
            .that().resideInAPackage(ROOT + "media.integration..")
            .should().dependOnClassesThat().resideInAnyPackage(SERVICE, CONTROLLER, REPOSITORY, DTO);

    @ArchTest
    static final ArchRule domain_types_are_plain = noClasses()
            .that().resideInAPackage(DOMAIN)
            .should().dependOnClassesThat().resideInAnyPackage(SERVICE, REPOSITORY, CONTROLLER, INTEGRATION, DTO);

    @ArchTest
    static final ArchRule dtos_do_not_use_services_or_repositories = noClasses()
            .that().resideInAPackage(DTO)
            .should().dependOnClassesThat().resideInAnyPackage(SERVICE, REPOSITORY, CONTROLLER, INTEGRATION);

    @ArchTest
    static final ArchRule controllers_are_hidden_and_secured = classes().that().areAnnotatedWith(Controller.class)
            .should().resideInAPackage(CONTROLLER).andShould().bePackagePrivate().andShould().beAnnotatedWith(Secured.class);

    @ArchTest
    static final ArchRule implementations_are_hidden = classes().that().resideInAnyPackage(SERVICE_IMPL, INTEGRATION_IMPL)
            .and().areTopLevelClasses().should().bePackagePrivate();

    @ArchTest
    static final ArchRule transport_records_live_in_dto = classes().that().haveSimpleNameEndingWith("Request")
            .or().haveSimpleNameEndingWith("Response").should().resideInAPackage(DTO).andShould().beRecords();

    @ArchTest
    static final ArchRule constructor_injection_only = noFields().should().beAnnotatedWith(Inject.class);

    private static String[] featurePackages(String... names) {
        return Arrays.stream(names).map(name -> ROOT + name + "..").toArray(String[]::new);
    }

    /** A dependency counts only when the target sits in a different feature than the origin. */
    private static ArchCondition<JavaClass> dependOnAnotherFeature(String... packageIdentifiers) {
        var forbidden = com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage(packageIdentifiers);
        return new ArchCondition<>("depend on another feature's " + String.join(", ", packageIdentifiers)) {
            @Override
            public void check(JavaClass origin, ConditionEvents events) {
                String feature = featureOf(origin);
                origin.getDirectDependenciesFromSelf().stream()
                        .filter(dependency -> forbidden.test(dependency.getTargetClass()))
                        .filter(dependency -> !feature.equals(featureOf(dependency.getTargetClass())))
                        .forEach(dependency -> events.add(SimpleConditionEvent.violated(dependency, dependency.getDescription())));
            }
        };
    }

    private static String featureOf(JavaClass type) {
        String name = type.getPackageName();
        return name.startsWith(ROOT) ? name.substring(ROOT.length()).split("\\.")[0] : "";
    }
}
