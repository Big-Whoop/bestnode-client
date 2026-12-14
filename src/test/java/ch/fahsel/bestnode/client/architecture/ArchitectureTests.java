package ch.fahsel.bestnode.client.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** The rules for the main code. */
@AnalyzeClasses(packages = "ch.fahsel.bestnode.client", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTests {

	@ArchTest
	static final ArchRule NOTHING_WAITS = ReactiveRules.NOTHING_WAITS;

	@ArchTest
	static final ArchRule ONLY_REACTOR_IS_ASYNCHRONOUS = ReactiveRules.ONLY_REACTOR_IS_ASYNCHRONOUS;

	@ArchTest
	static final ArchRule NO_ASYNC_OR_SCHEDULED = ReactiveRules.NO_ASYNC_OR_SCHEDULED;

	@ArchTest
	static final ArchRule NO_ASYNC_OR_SCHEDULED_CLASSES = ReactiveRules.NO_ASYNC_OR_SCHEDULED_CLASSES;

	@ArchTest
	static final ArchRule HANDS_OFF_ONLY_IN_WRAPPERS = ReactiveRules.HANDS_OFF_ONLY_IN_WRAPPERS;

	@ArchTest
	static final ArchRule SUBSCRIBED_ONLY_IN_THE_START_OF_A_LIFECYCLE = ReactiveRules.SUBSCRIBED_ONLY_IN_THE_START_OF_A_LIFECYCLE;

	/** Engines run through the process executor; nothing else starts a process. */
	@ArchTest
	static final ArchRule ONLY_THE_PROCESS_EXECUTOR_STARTS_PROCESSES = noClasses().that()
		.resideOutsideOfPackage("ch.fahsel.bestnode.client.process.reactive..")
		.should()
		.dependOnClassesThat()
		.areAssignableTo(ProcessBuilder.class)
		.orShould()
		.callMethodWhere(DescribedPredicate.describe("Runtime.exec",
				call -> call.getTargetOwner().isEquivalentTo(Runtime.class) && call.getName().equals("exec")))
		.because("only the process executor can end a process tree on cancel");

	/**
	 * The connection to the server lives in one package; the downloads of catalogue engines in another, which uses
	 * nothing but Reactor Netty's HTTP client (server ADR 0039).
	 */
	@ArchTest
	static final ArchRule ONLY_LINK_TALKS_TO_THE_SERVER = noClasses().that()
		.resideOutsideOfPackages("ch.fahsel.bestnode.client.link..", "ch.fahsel.bestnode.client.catalogue..")
		.should()
		.dependOnClassesThat()
		.resideInAnyPackage("org.springframework.web.reactive.socket..",
				"org.springframework.web.reactive.function.client..", "reactor.netty.http.client..")
		.because("one place owns the connection, its authentication and its reconnects");

	/** Only the catalogue downloads engines, with Reactor Netty's HTTP client, never a WebSocket or WebClient. */
	@ArchTest
	static final ArchRule ONLY_THE_CATALOGUE_DOWNLOADS_ENGINES = noClasses().that()
		.resideInAPackage("ch.fahsel.bestnode.client.catalogue..")
		.should()
		.dependOnClassesThat()
		.resideInAnyPackage("org.springframework.web.reactive.socket..",
				"org.springframework.web.reactive.function.client..", "ch.fahsel.bestnode.client.link..")
		.because("the catalogue requests only its own URLs and never talks to a server (server ADR 0039)");

	/** The client serves HTTP only for its web UI, and only from one package (ADR 1003). */
	@ArchTest
	static final ArchRule ONLY_THE_UI_SERVES_HTTP = noClasses().that()
		.resideOutsideOfPackage("ch.fahsel.bestnode.client.ui..")
		.should()
		.dependOnClassesThat()
		.resideInAnyPackage("org.springframework.web.reactive.function.server..", "org.springframework.http.server..",
				"org.springframework.web.bind.annotation..", "reactor.netty.http.server..")
		.because("the web UI's protection (key, cookie, Host and Origin) must stand in front of everything it serves");

	@ArchTest
	static final ArchRule CONSTRUCTOR_INJECTION_ONLY = ConventionRules.CONSTRUCTOR_INJECTION_ONLY;

	@ArchTest
	static final ArchRule NO_VALUE_ON_A_MEMBER = ConventionRules.NO_VALUE_ON_A_MEMBER;

	@ArchTest
	static final ArchRule NO_VALUE_ON_A_PARAMETER = ConventionRules.NO_VALUE_ON_A_PARAMETER;

	@ArchTest
	static final ArchRule CONFIGURATION_PROPERTIES_ARE_RECORDS_NAMED_PROPERTIES = ConventionRules.CONFIGURATION_PROPERTIES_ARE_RECORDS_NAMED_PROPERTIES;

	@ArchTest
	static final ArchRule NO_DEPRECATED_API = ConventionRules.NO_DEPRECATED_API;

	@ArchTest
	static final ArchRule NO_GENERIC_EXCEPTIONS = ConventionRules.NO_GENERIC_EXCEPTIONS;

	@ArchTest
	static final ArchRule NO_STANDARD_STREAMS = ConventionRules.NO_STANDARD_STREAMS;

	@ArchTest
	static final ArchRule NO_JAVA_UTIL_LOGGING = ConventionRules.NO_JAVA_UTIL_LOGGING;

	@ArchTest
	static final ArchRule LOGGERS_ARE_NAMED_LOG = ConventionRules.LOGGERS_ARE_NAMED_LOG;
}
