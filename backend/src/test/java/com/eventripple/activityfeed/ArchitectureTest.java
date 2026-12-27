package com.eventripple.activityfeed;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

@AnalyzeClasses(
        packages = "com.eventripple.activityfeed",
        importOptions = ImportOption.DoNotIncludeTests.class
)
class ArchitectureTest {

    @ArchTest
    static final ArchRule controllersMustNotDependOnRepositories =
            noClasses()
                    .that().resideInAPackage("..controller..")
                    .should().dependOnClassesThat().resideInAPackage("..repository..");

    @ArchTest
    static final ArchRule controllersMustNotReturnEntities =
            methods()
                    .that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
                    .and().arePublic()
                    .should(notReturnEntityTypes());

    @ArchTest
    static final ArchRule repositoriesMustNotDependOnControllersOrServices =
            noClasses()
                    .that().resideInAPackage("..repository..")
                    .should().dependOnClassesThat().resideInAnyPackage("..controller..", "..service..");

    @ArchTest
    static final ArchRule restControllersFollowNamingAndPackage =
            classes()
                    .that().areAnnotatedWith(RestController.class)
                    .should().haveSimpleNameEndingWith("Controller")
                    .andShould().resideInAPackage("..controller..");

    @ArchTest
    static final ArchRule servicesFollowNamingAndPackage =
            classes()
                    .that().areAnnotatedWith(Service.class)
                    .should().haveSimpleNameEndingWith("Service")
                    .andShould().resideInAnyPackage("..service..", "..messaging..");

    @ArchTest
    static final ArchRule jpaRepositoriesFollowNamingAndPackage =
            classes()
                    .that().areAssignableTo(JpaRepository.class)
                    .should().haveSimpleNameEndingWith("Repository")
                    .andShould().resideInAPackage("..repository..");

    @ArchTest
    static final ArchRule mappersFollowNaming =
            classes()
                    .that().resideInAPackage("..mapper..")
                    .should().haveSimpleNameEndingWith("Mapper");

    @ArchTest
    static final ArchRule noFieldAutowiredInjection =
            noFields().should().beAnnotatedWith(Autowired.class);

    private static ArchCondition<JavaMethod> notReturnEntityTypes() {
        return new ArchCondition<>("not return @Entity types directly or wrapped") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                Set<JavaClass> involved = method.getReturnType().getAllInvolvedRawTypes();
                for (JavaClass type : involved) {
                    if (type.isAnnotatedWith(Entity.class)) {
                        String message = String.format(
                                "Method %s returns entity type %s",
                                method.getFullName(),
                                type.getName()
                        );
                        events.add(SimpleConditionEvent.violated(method, message));
                    }
                }
            }
        };
    }
}
