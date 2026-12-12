package ch.fahsel.bestnode.client;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** The BestNode client: runs the user's UCI engines locally and connects them to a BestNode server. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class BestNodeClientApplication {

	public static void main(String[] args) {
		SpringApplication application = new SpringApplication(BestNodeClientApplication.class);
		// so that the web UI can open the default browser (F10); without a desktop it only logs its address
		application.setHeadless(false);
		application.run(args);
	}
}
