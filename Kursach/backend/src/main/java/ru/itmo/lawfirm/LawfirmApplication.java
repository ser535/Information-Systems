package ru.itmo.lawfirm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LawfirmApplication {
    public static void main(String[] args) {
        SpringApplication.run(LawfirmApplication.class, args);
    }
}
