package top.yms.storage.entity.admin;

/** 设置系统配额请求体 */
public class QuotaDto {
    private String sysId;
    private long maxSize;
    private int maxFiles;
    private boolean enabled = true;

    public String getSysId() { return sysId; }
    public void setSysId(String sysId) { this.sysId = sysId; }
    public long getMaxSize() { return maxSize; }
    public void setMaxSize(long maxSize) { this.maxSize = maxSize; }
    public int getMaxFiles() { return maxFiles; }
    public void setMaxFiles(int maxFiles) { this.maxFiles = maxFiles; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
