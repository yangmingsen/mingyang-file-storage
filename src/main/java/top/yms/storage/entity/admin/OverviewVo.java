package top.yms.storage.entity.admin;

import java.util.List;

/** 管理端概览统计 */
public class OverviewVo {
    private long fileCount;
    private long totalSize;
    private long systemCount;
    private long requestLogCount;
    private long todayUploadCount;
    private List<StatItem> bySystem;
    private List<StatItem> byType;
    private List<StatItem> dailyTrend;
    private String basePath;
    private String baseUrl;
    private String writeStrategy;
    private String excludePath;

    public static class StatItem {
        private String name;
        private long count;
        private long size;

        public StatItem() {
        }

        public StatItem(String name, long count) {
            this(name, count, 0L);
        }

        public StatItem(String name, long count, long size) {
            this.name = name;
            this.count = count;
            this.size = size;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public long getSize() {
            return size;
        }

        public void setSize(long size) {
            this.size = size;
        }
    }

    public long getFileCount() {
        return fileCount;
    }

    public void setFileCount(long fileCount) {
        this.fileCount = fileCount;
    }

    public long getTotalSize() {
        return totalSize;
    }

    public void setTotalSize(long totalSize) {
        this.totalSize = totalSize;
    }

    public long getSystemCount() {
        return systemCount;
    }

    public void setSystemCount(long systemCount) {
        this.systemCount = systemCount;
    }

    public long getRequestLogCount() {
        return requestLogCount;
    }

    public void setRequestLogCount(long requestLogCount) {
        this.requestLogCount = requestLogCount;
    }

    public long getTodayUploadCount() {
        return todayUploadCount;
    }

    public void setTodayUploadCount(long todayUploadCount) {
        this.todayUploadCount = todayUploadCount;
    }

    public List<StatItem> getBySystem() {
        return bySystem;
    }

    public void setBySystem(List<StatItem> bySystem) {
        this.bySystem = bySystem;
    }

    public List<StatItem> getByType() {
        return byType;
    }

    public void setByType(List<StatItem> byType) {
        this.byType = byType;
    }

    public List<StatItem> getDailyTrend() {
        return dailyTrend;
    }

    public void setDailyTrend(List<StatItem> dailyTrend) {
        this.dailyTrend = dailyTrend;
    }

    public String getBasePath() {
        return basePath;
    }

    public void setBasePath(String basePath) {
        this.basePath = basePath;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getWriteStrategy() {
        return writeStrategy;
    }

    public void setWriteStrategy(String writeStrategy) {
        this.writeStrategy = writeStrategy;
    }

    public String getExcludePath() {
        return excludePath;
    }

    public void setExcludePath(String excludePath) {
        this.excludePath = excludePath;
    }
}
