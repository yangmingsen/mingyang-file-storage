package top.yms.storage.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 管理后台登录配置（可通过 application-*.yml 覆盖）。
 */
@ConfigurationProperties(prefix = "admin")
public class AdminProperties {

    /** 管理员账号 */
    private String username = "admin";

    /** 管理员密码 */
    private String password = "admin123";

    /** 登录令牌签名密钥，生产环境建议通过环境变量或配置覆盖 */
    private String secret = "mingyang-file-storage-admin-secret-2026";

    /** 登录令牌有效期（小时） */
    private long tokenHours = 24;

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public long getTokenHours() {
        return tokenHours;
    }

    public void setTokenHours(long tokenHours) {
        this.tokenHours = tokenHours;
    }
}
