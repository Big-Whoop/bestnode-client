package ch.fahsel.bestnode.client.architecture;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** The rules for the test code. */
@AnalyzeClasses(packages = "ch.fahsel.bestnode.client", importOptions = ImportOption.OnlyIncludeTests.class)
class TestConventionTests {

	@ArchTest
	static final ArchRule TEST_CLASSES_ARE_NAMED_TESTS = ConventionRules.TEST_CLASSES_ARE_NAMED_TESTS;

	@ArchTest
	static final ArchRule NO_DISABLED_TEST_CLASS = ConventionRules.NO_DISABLED_TEST_CLASS;

	@ArchTest
	static final ArchRule NO_DISABLED_TEST_METHOD = ConventionRules.NO_DISABLED_TEST_METHOD;
}
