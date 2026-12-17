package ch.fahsel.bestnode.client.settings;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The language of the client's web UI and tray (F48).
 *
 * @param language a language with a file in {@code i18n/}, such as {@code de}; empty for Automatic, the browser's
 *        language for the web UI and the system's for the tray; chosen on the General tab and saved in the settings
 *        file
 */
@ConfigurationProperties("bestnode")
public record LanguageProperties(String language) {
}
