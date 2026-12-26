package top.yms.storage.entity.admin;

import java.util.List;

/** 磁盘与数据库一致性巡检结果 */
public class InspectVo {
    /** 数据库中存在但磁盘文件缺失 */
    private List<String> missingOnDisk;
    /** 磁盘存在但数据库无对应记录（孤儿文件，相对 basePath） */
    private List<String> orphanOnDisk;
    private long missingCount;
    private long orphanCount;
    private long dbFileCount;
    private long diskFileCount;
    private long recycleCount;
    private String basePath;

    public List<String> getMissingOnDisk() { return missingOnDisk; }
    public void setMissingOnDisk(List<String> missingOnDisk) { this.missingOnDisk = missingOnDisk; }
    public List<String> getOrphanOnDisk() { return orphanOnDisk; }
    public void setOrphanOnDisk(List<String> orphanOnDisk) { this.orphanOnDisk = orphanOnDisk; }
    public long getMissingCount() { return missingCount; }
    public void setMissingCount(long missingCount) { this.missingCount = missingCount; }
    public long getOrphanCount() { return orphanCount; }
    public void setOrphanCount(long orphanCount) { this.orphanCount = orphanCount; }
    public long getDbFileCount() { return dbFileCount; }
    public void setDbFileCount(long dbFileCount) { this.dbFileCount = dbFileCount; }
    public long getDiskFileCount() { return diskFileCount; }
    public void setDiskFileCount(long diskFileCount) { this.diskFileCount = diskFileCount; }
    public long getRecycleCount() { return recycleCount; }
    public void setRecycleCount(long recycleCount) { this.recycleCount = recycleCount; }
    public String getBasePath() { return basePath; }
    public void setBasePath(String basePath) { this.basePath = basePath; }
}
