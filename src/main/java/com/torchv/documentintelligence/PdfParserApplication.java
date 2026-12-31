package com.torchv.documentintelligence;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class PdfParserApplication {

    public static void main(String[] args) {
        SpringApplication.run(PdfParserApplication.class, args);
    }
}
