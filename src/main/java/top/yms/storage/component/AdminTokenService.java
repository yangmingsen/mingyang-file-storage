package top.yms.storage.component;

import org.springframework.stereotype.Component;
import top.yms.storage.config.AdminProperties;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 无状态管理员登录令牌（HMAC-SHA256 签名），无需 Redis / 会话表。
 * 令牌格式：base64url(payload) + "." + base64url(signature)，payload = username|expireEpochMs。
 */
@Component
public class AdminTokenService {

    private static final String HMAC_SHA256 = "HmacSHA256";

    private final AdminProperties properties;

    public AdminTokenService(AdminProperties properties) {
        this.properties = properties;
    }

    public boolean checkCredentials(String username, String password) {
        return properties.getUsername().equals(username) && properties.getPassword().equals(password);
    }

    public String issue(String username) {
        long expire = System.currentTimeMillis() + properties.getTokenHours() * 3600_000L;
        String payload = username + "|" + expire;
        String p = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String s = Base64.getUrlEncoder().withoutPadding().encodeToString(sign(p));
        return p + "." + s;
    }

    public boolean verify(String token, String username) {
        if (token == null || !token.contains(".")) {
            return false;
        }
        String[] parts = token.split("\\.", 2);
        if (parts.length != 2) {
            return false;
        }
        byte[] expect = sign(parts[0]);
        byte[] actual;
        try {
            actual = Base64.getUrlDecoder().decode(parts[1]);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!MessageDigest.isEqual(expect, actual)) {
            return false;
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return false;
        }
        int idx = payload.lastIndexOf('|');
        if (idx < 0) {
            return false;
        }
        String user = payload.substring(0, idx);
        if (!properties.getUsername().equals(user) || (username != null && !username.equals(user))) {
            return false;
        }
        try {
            return Long.parseLong(payload.substring(idx + 1)) > System.currentTimeMillis();
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private byte[] sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(properties.getSecret().getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("init hmac error", e);
        }
    }
}
