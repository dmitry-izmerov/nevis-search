package io.nevis.search;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@ConfigurationPropertiesScan
@EnableScheduling
@SpringBootApplication(scanBasePackages = "io.nevis")
public class NevisApplication {
    public static void main(String[] args) {
        SpringApplication.run(NevisApplication.class, args);
    }
}
