package ch.fahsel.bestnode.client.play;

/**
 * What the running games use now by their engines' footprints, against the limits (F22).
 *
 * @param threads the threads in use
 * @param memoryMb the memory in use, in MB
 * @param autoThreads of which games of tournaments the engines joined by themselves
 * @param autoMemoryMb of which likewise
 * @param maxThreads the threads limit
 * @param maxMemoryMb the memory limit
 * @param shareThreads the auto-join share of the threads
 * @param shareMemoryMb the auto-join share of the memory
 */
public record Load(int threads, long memoryMb, int autoThreads, long autoMemoryMb, int maxThreads, long maxMemoryMb,
		int shareThreads, long shareMemoryMb) {
}
