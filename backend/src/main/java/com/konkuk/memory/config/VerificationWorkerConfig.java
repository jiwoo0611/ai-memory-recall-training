package com.konkuk.memory.config;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration(proxyBeanMethods=false)
public class VerificationWorkerConfig {
    @Bean("verificationWorker")
    public ThreadPoolTaskExecutor verificationWorker() {
        var executor=new ThreadPoolTaskExecutor();executor.setCorePoolSize(1);executor.setMaxPoolSize(1);
        executor.setQueueCapacity(8);executor.setThreadNamePrefix("question-verification-");
        executor.setWaitForTasksToCompleteOnShutdown(false);executor.initialize();return executor;
    }
}
