package top.yms.storage.entity.admin;

import top.yms.storage.entity.UploadResp;

import java.util.List;

/** 分片上传初始化响应 */
public class ChunkInitVo {
    /** 是否命中秒传（命中时 uploadResp 直接可用，无需再传分片） */
    private boolean instant;
    private String sessionId;
    private Integer totalChunks;
    private Long chunkSize;
    /** 已上传分片序号（断点续传时前端跳过这些分片） */
    private List<Integer> uploadedChunks;
    private UploadResp uploadResp;

    public boolean isInstant() { return instant; }
    public void setInstant(boolean instant) { this.instant = instant; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public Integer getTotalChunks() { return totalChunks; }
    public void setTotalChunks(Integer totalChunks) { this.totalChunks = totalChunks; }
    public Long getChunkSize() { return chunkSize; }
    public void setChunkSize(Long chunkSize) { this.chunkSize = chunkSize; }
    public List<Integer> getUploadedChunks() { return uploadedChunks; }
    public void setUploadedChunks(List<Integer> uploadedChunks) { this.uploadedChunks = uploadedChunks; }
    public UploadResp getUploadResp() { return uploadResp; }
    public void setUploadResp(UploadResp uploadResp) { this.uploadResp = uploadResp; }
}
