
package com.library_management.common.config;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.library_management.catalog.dto.BookResponse;
import com.library_management.catalog.dto.PageResponse;

import lombok.extern.slf4j.Slf4j;

import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;
import java.util.Map;

@Configuration
@EnableCaching
@Slf4j
public class CacheConfig implements CachingConfigurer {

    public static final String BOOK_DETAILS =
            "catalog:details";

    public static final String BOOK_SEARCH =
            "catalog:search";

    @Bean
    public RedisCacheManager cacheManager(
            RedisConnectionFactory connectionFactory,
            ObjectMapper objectMapper) {

        var detailsSerializer =
                new Jackson2JsonRedisSerializer<>(
                        objectMapper,
                        BookResponse.class
                );

        JavaType searchType =
                objectMapper.getTypeFactory()
                        .constructParametricType(
                                PageResponse.class,
                                BookResponse.class
                        );

        var searchSerializer =
                new Jackson2JsonRedisSerializer
                        <PageResponse<BookResponse>>(
                        objectMapper,
                        searchType
                );

        RedisCacheConfiguration defaults =
                RedisCacheConfiguration
                        .defaultCacheConfig()
                        .disableCachingNullValues();

        RedisCacheConfiguration detailsConfig =
                defaults
                        .entryTtl(Duration.ofMinutes(10))
                        .serializeValuesWith(
                                RedisSerializationContext
                                        .SerializationPair
                                        .fromSerializer(
                                                detailsSerializer
                                        )
                        );

        RedisCacheConfiguration searchConfig =
                defaults
                        .entryTtl(Duration.ofMinutes(5))
                        .serializeValuesWith(
                                RedisSerializationContext
                                        .SerializationPair
                                        .fromSerializer(
                                                searchSerializer
                                        )
                        );

        return RedisCacheManager
                .builder(connectionFactory)
                .cacheDefaults(defaults)
                .withInitialCacheConfigurations(
                        Map.of(
                                BOOK_DETAILS, detailsConfig,
                                BOOK_SEARCH, searchConfig
                        )
                )
                .disableCreateOnMissingCache()
                .build();
    }

    @Bean
    @Override
    public CacheErrorHandler errorHandler() {

        return new CacheErrorHandler() {

            @Override
            public void handleCacheGetError(
                    RuntimeException exception,
                    Cache cache,
                    Object key) {

                log.warn(
                        "Cache read failed: {}",
                        cache.getName()
                );
            }

            @Override
            public void handleCachePutError(
                    RuntimeException exception,
                    Cache cache,
                    Object key,
                    Object value) {

                log.warn(
                        "Cache write failed: {}",
                        cache.getName()
                );
            }

            @Override
            public void handleCacheEvictError(
                    RuntimeException exception,
                    Cache cache,
                    Object key) {

                log.warn(
                        "Cache eviction failed: {}",
                        cache.getName()
                );
            }

            @Override
            public void handleCacheClearError(
                    RuntimeException exception,
                    Cache cache) {

                log.warn(
                        "Cache clear failed: {}",
                        cache.getName()
                );
            }
        };
    }
}
