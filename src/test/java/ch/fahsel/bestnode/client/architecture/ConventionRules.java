package ch.fahsel.bestnode.client.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMembers;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.conditions.ArchConditions;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The conventions of {@code CLAUDE.md}, as ArchUnit rules. Changed only by a decision with an ADR. */
final class ConventionRules {

	static final ArchRule CONSTRUCTOR_INJECTION_ONLY = GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION
		.allowEmptyShould(true);

	static final ArchRule NO_VALUE_ON_A_MEMBER = noMembers().should()
		.beAnnotatedWith(Value.class)
		.because("configuration is read through @ConfigurationProperties records");

	static final ArchRule NO_VALUE_ON_A_PARAMETER = codeUnits().should(notHaveAParameterAnnotatedWithValue())
		.because("configuration is read through @ConfigurationProperties records");

	static final ArchRule CONFIGURATION_PROPERTIES_ARE_RECORDS_NAMED_PROPERTIES = classes().that()
		.areAnnotatedWith(ConfigurationProperties.class)
		.should(ArchConditions.be(DescribedPredicate.describe("records", JavaClass::isRecord)))
		.andShould()
		.haveSimpleNameEndingWith("Properties")
		.allowEmptyShould(true);

	static final ArchRule NO_DEPRECATED_API = GeneralCodingRules.DEPRECATED_API_SHOULD_NOT_BE_USED;

	static final ArchRule NO_GENERIC_EXCEPTIONS = GeneralCodingRules.NO_CLASSES_SHOULD_THROW_GENERIC_EXCEPTIONS;

	static final ArchRule NO_STANDARD_STREAMS = GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

	static final ArchRule NO_JAVA_UTIL_LOGGING = GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

	static final ArchRule LOGGERS_ARE_NAMED_LOG = fields().that()
		.haveRawType(Logger.class)
		.should()
		.haveName("LOG")
		.andShould()
		.beStatic()
		.andShould()
		.beFinal()
		.allowEmptyShould(true);

	/** For the test classes. */
	static final ArchRule TEST_CLASSES_ARE_NAMED_TESTS = classes().that()
		.containAnyMethodsThat(DescribedPredicate.describe("are tests", method -> method.isAnnotatedWith(Test.class)))
		.should()
		.haveSimpleNameEndingWith("Tests");

	/** For the test classes. */
	static final ArchRule NO_DISABLED_TEST_CLASS = noClasses().should().beAnnotatedWith(Disabled.class);

	/** For the test classes. */
	static final ArchRule NO_DISABLED_TEST_METHOD = methods().should()
		.notBeAnnotatedWith(Disabled.class)
		.because("a test that fails is fixed or removed, never switched off");

	private ConventionRules() {
	}

	private static ArchCondition<JavaCodeUnit> notHaveAParameterAnnotatedWithValue() {
		return new ArchCondition<>("not have a parameter annotated with @Value") {
			@Override
			public void check(JavaCodeUnit codeUnit, ConditionEvents events) {
				boolean annotated = codeUnit.getParameters()
					.stream()
					.anyMatch(parameter -> parameter.isAnnotatedWith(Value.class));
				if (annotated) {
					events.add(SimpleConditionEvent.violated(codeUnit,
							codeUnit.getFullName() + " has a parameter annotated with @Value"));
				}
			}
		};
	}
}
