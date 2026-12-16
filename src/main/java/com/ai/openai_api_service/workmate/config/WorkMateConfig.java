package com.ai.openai_api_service.workmate.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(WorkMateProperties.class)
public class WorkMateConfig {
}
