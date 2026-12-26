package top.yms.storage.entity.admin;

import java.time.LocalDateTime;

/** 新增/编辑授权系统入参 */
public class AdminSystemDto {
    private String systemId;
    private String systemName;
    private String authToken;
    private String status;
    private LocalDateTime authExpireTime;

    public String getSystemId() {
        return systemId;
    }

    public void setSystemId(String systemId) {
        this.systemId = systemId;
    }

    public String getSystemName() {
        return systemName;
    }

    public void setSystemName(String systemName) {
        this.systemName = systemName;
    }

    public String getAuthToken() {
        return authToken;
    }

    public void setAuthToken(String authToken) {
        this.authToken = authToken;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getAuthExpireTime() {
        return authExpireTime;
    }

    public void setAuthExpireTime(LocalDateTime authExpireTime) {
        this.authExpireTime = authExpireTime;
    }
}
