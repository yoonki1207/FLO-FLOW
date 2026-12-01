package io.github.yoonki1207.floflow.api.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled} methods, such as the outbox relay. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
