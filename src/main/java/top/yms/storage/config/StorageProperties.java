package top.yms.storage.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 存储写入相关配置，键名与旧版完全一致（storage.base.path / storage.base.url / storage.write-strategy）。
 */
@ConfigurationProperties(prefix = "storage")
public class StorageProperties {

    private Base base = new Base();

    /** 写入策略：DATE / HASH / RING，默认 RING */
    private String writeStrategy = "RING";

    public Base getBase() {
        return base;
    }

    public void setBase(Base base) {
        this.base = base;
    }

    public String getWriteStrategy() {
        return writeStrategy;
    }

    public void setWriteStrategy(String writeStrategy) {
        this.writeStrategy = writeStrategy;
    }

    /** 便捷方法 */
    public String getBasePath() {
        return base.getPath();
    }

    public String getBaseUrl() {
        return base.getUrl();
    }

    public static class Base {
        /** 文件落盘根目录 */
        private String path;
        /** 对外访问前缀（用于拼接 viewUrl / downloadUrl） */
        private String url;

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }
    }
}
