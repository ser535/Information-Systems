package ru.itmo.lawfirm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LawfirmApplication {
    public static void main(String[] args) {
        var app = SpringApplication.run(LawfirmApplication.class, args);
        if (app.getEnvironment().getProperty("LEXFLOW_SETUP", Boolean.class, false)) {
            app.close();
        }
    }
}
