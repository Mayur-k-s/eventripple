package com.eventripple.mail;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

@AnalyzeClasses(
        packages = "com.eventripple.mail",
        importOptions = ImportOption.DoNotIncludeTests.class
)
class MailArchitectureTest {

    @ArchTest
    static final ArchRule noFieldAutowiredInjection =
            noFields().should().beAnnotatedWith(Autowired.class).allowEmptyShould(true);

    @ArchTest
    static final ArchRule onlyApplicationClassLivesInMailModule =
            classes().should().beAnnotatedWith(SpringBootApplication.class);
}
