package ch.fahsel.bestnode.client.settings;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The client's icon in the tray, the panel or the menu bar (F29).
 *
 * @param enabled whether the icon is shown; also switched on the General tab and saved in the settings file
 */
@ConfigurationProperties("bestnode.tray")
public record TrayProperties(@DefaultValue("true") boolean enabled) {
}
