package com.unseenletter;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@MapperScan("com.unseenletter.mapper")
@EnableScheduling
@EnableAsync
public class UnseenLetterApplication {
    public static void main(String[] args) {
        SpringApplication.run(UnseenLetterApplication.class, args);
    }
}
