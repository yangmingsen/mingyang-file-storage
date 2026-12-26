package top.yms.storage.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import top.yms.storage.component.IdWorker;

@Configuration
@EnableConfigurationProperties({StorageProperties.class, AdminProperties.class})
public class BeanConfig {

    /** 与旧版保持相同的 workerId=0、datacenterId=2，保证雪花 ID 不回退 */
    @Bean
    public IdWorker idWorker() {
        return new IdWorker(0, 2);
    }
}
