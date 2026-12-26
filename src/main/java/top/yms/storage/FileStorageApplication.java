package top.yms.storage;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import top.yms.storage.client.config.StorageClientAutoConfiguration;

/**
 * 文件存储服务启动类。
 * 排除客户端 SDK 的自动配置，服务端进程不需要 StorageClient bean。
 */
@SpringBootApplication(exclude = StorageClientAutoConfiguration.class)
@MapperScan("top.yms.storage.mapper")
public class FileStorageApplication {

    public static void main(String[] args) {
        SpringApplication.run(FileStorageApplication.class, args);
    }
}
