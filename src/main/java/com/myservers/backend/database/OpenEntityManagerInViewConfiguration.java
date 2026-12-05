package com.myservers.backend.database;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * "Open EntityManager in view", as Spring Boot sets it up by default (older controllers rely on it to
 * serialize lazy relations), except on long-lived responses.
 * <p>
 * The interceptor keeps a request's EntityManager, and the database connection it took, until the
 * response ends. For the live updates stream that is up to 15 minutes: a few open tabs would hold every
 * connection of the pool and stop the whole API. That path does not get one; its queries run in their
 * own short transactions. Declaring this interceptor makes Spring Boot skip its own.
 */
@Configuration
public class OpenEntityManagerInViewConfiguration implements WebMvcConfigurer {

    /** Responses that stay open: no EntityManager held for their lifetime. */
    static final String[] LONG_LIVED = {"/api/v1/me/notifications/stream"};

    @Bean
    public OpenEntityManagerInViewInterceptor openEntityManagerInViewInterceptor() {
        return new OpenEntityManagerInViewInterceptor();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addWebRequestInterceptor(openEntityManagerInViewInterceptor()).excludePathPatterns(LONG_LIVED);
    }
}
