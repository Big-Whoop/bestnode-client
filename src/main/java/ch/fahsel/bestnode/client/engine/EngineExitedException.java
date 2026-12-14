package ch.fahsel.bestnode.client.engine;

import java.util.Optional;

/** The engine's process ended while an answer was waited for. */
public class EngineExitedException extends EngineException {

	private static final long serialVersionUID = 1L;

	/** The exit code of a process that died of an illegal instruction: SIGILL on Linux and macOS (128 + 4). */
	private static final int SIGILL = 132;

	/** Windows' {@code STATUS_ILLEGAL_INSTRUCTION}, {@code 0xC000001D}, as Java reports it. */
	private static final int STATUS_ILLEGAL_INSTRUCTION = 0xC000001D;

	/** The process's exit code, {@code null} when it is not known. */
	private final Integer exitCode;

	public EngineExitedException(String engine) {
		this(engine + " exited", null);
	}

	/**
	 * @param message what exited, and when
	 * @param exitCode the process's exit code, {@code null} when it is not known
	 */
	public EngineExitedException(String message, Integer exitCode) {
		super(exitCode == null ? message : message + " (exit code " + exitCode + ")");
		this.exitCode = exitCode;
	}

	/** The process's exit code, empty when it is not known. */
	public Optional<Integer> exitCode() {
		return java.util.Optional.ofNullable(exitCode);
	}

	/**
	 * Whether the process died of an illegal instruction: its build needs an instruction set this processor lacks
	 * (F25).
	 */
	public boolean illegalInstruction() {
		return exitCode != null && (exitCode == SIGILL || exitCode == STATUS_ILLEGAL_INSTRUCTION);
	}
}
