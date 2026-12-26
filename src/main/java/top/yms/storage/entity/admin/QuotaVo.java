package top.yms.storage.entity.admin;

/** 系统容量配额与当前用量 */
public class QuotaVo {
    private String sysId;
    private long fileCount;
    private long totalSize;
    private long maxSize;
    private int maxFiles;
    private boolean enabled;

    public String getSysId() { return sysId; }
    public void setSysId(String sysId) { this.sysId = sysId; }
    public long getFileCount() { return fileCount; }
    public void setFileCount(long fileCount) { this.fileCount = fileCount; }
    public long getTotalSize() { return totalSize; }
    public void setTotalSize(long totalSize) { this.totalSize = totalSize; }
    public long getMaxSize() { return maxSize; }
    public void setMaxSize(long maxSize) { this.maxSize = maxSize; }
    public int getMaxFiles() { return maxFiles; }
    public void setMaxFiles(int maxFiles) { this.maxFiles = maxFiles; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
