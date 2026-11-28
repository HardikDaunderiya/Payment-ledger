package com.hardik.payledger.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Drives {@code OutboxRelay}'s polling. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
