package ch.fahsel.bestnode.client.play;

/**
 * How many engines are loaded and busy now, and the limits.
 *
 * @param loaded engines loaded: seats held and engines being read
 * @param busy engines that may search or ponder, by the server's cost rules
 * @param maxLoaded the limit {@code loaded}
 * @param maxBusy the limit {@code busy}
 */
public record Load(int loaded, int busy, int maxLoaded, int maxBusy) {
}
