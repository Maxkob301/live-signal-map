package com.signalmap.liveSignalMap;

import com.signalmap.liveSignalMap.config.RequestLimitsProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(RequestLimitsProperties.class)
public class LiveSignalMapApplication {

	public static void main(String[] args) {
		SpringApplication.run(LiveSignalMapApplication.class, args);
	}

}
