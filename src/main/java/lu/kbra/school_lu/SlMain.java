package lu.kbra.school_lu;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class SlMain {

	public static void main(final String[] args) {
		SpringApplication.run(SlMain.class, args);
	}

}
